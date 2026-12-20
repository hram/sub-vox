"""Score the per-frame raw OCR JSONL against a frozen, visually annotated sample."""

import argparse
from hashlib import sha256
import json
from pathlib import Path
import re
import unicodedata
from stitch_video_lines import stitch_lines


_REFERENCE_SPEAKER = re.compile(r"^[А-ЯЁ][а-яё]+(?: [А-ЯЁа-яё][а-яё]+)?:")


def canonical(text: str, alnum: bool) -> str:
    text = unicodedata.normalize("NFC", text)
    if alnum:
        return "".join(char for char in text.casefold() if char.isalnum())
    return " ".join(text.split())


def edits(reference: str, actual: str) -> tuple[int, int, int]:
    """Return substitutions, deletions and insertions for a minimum edit alignment."""
    previous = [(0, 0, index) for index in range(len(actual) + 1)]
    for row, expected in enumerate(reference, 1):
        current = [(0, row, 0)]
        for col, observed in enumerate(actual, 1):
            s, d, i = previous[col - 1]
            replace = (s + (observed != expected), d, i)
            s, d, i = previous[col]
            delete = (s, d + 1, i)
            s, d, i = current[col - 1]
            insert = (s, d, i + 1)
            current.append(min((replace, delete, insert), key=sum))
        previous = current
    return previous[-1]


def score(reference: dict, raw: list[dict]) -> dict:
    start, end = reference["interval_seconds"]
    fps = reference["fps"]
    expected_count = round((end - start) * fps)
    frames = {round((frame["time"] - start) * fps): frame for frame in raw}
    if len(raw) != expected_count or frames.keys() != set(range(expected_count)):
        raise ValueError(f"Expected {expected_count} raw frames with one sample per tick")
    if any(abs(frame["time"] - (start + index / fps)) > 1e-4 for index, frame in frames.items()):
        raise ValueError("Raw sample timestamps do not match the reference grid")

    totals = {
        key: {"reference_characters": 0, "substitutions": 0, "deletions": 0, "insertions": 0}
        for key in ("strict", "alphanumeric")
    }
    counts = dict(text_frames=0, blank_frames=0, missed_text_frames=0, false_alarm_blank_frames=0,
                  exact_text_frames=0, missed_objective_frames=0, objective_frames=0)
    cases = []
    for index, rows in reference["frames"].items():
        frame = frames[int(index)]
        observed_rows = sorted(frame["lines"], key=lambda row: row["y"])
        expected = " ".join(rows)
        observed = " ".join(row["text"] for row in observed_rows)
        actual = canonical(observed, False)
        truth = canonical(expected, False)
        if truth:
            counts["text_frames"] += 1
            counts["missed_text_frames"] += not actual
            counts["exact_text_frames"] += truth == actual
        else:
            counts["blank_frames"] += 1
            counts["false_alarm_blank_frames"] += bool(actual)
        if int(index) in reference["objective_frame_indices"]:
            counts["objective_frames"] += 1
            counts["missed_objective_frames"] += not any(
                row["objective"] and canonical(row["text"], False) for row in observed_rows
            )
        case = {"frame": int(index), "time": frame["time"], "reference": rows,
                "raw_ocr": [row["text"] for row in observed_rows]}
        for key, total in totals.items():
            normalize_alnum = key == "alphanumeric"
            target = canonical(expected, normalize_alnum)
            result = canonical(observed, normalize_alnum)
            substitutions, deletions, insertions = edits(target, result)
            total["reference_characters"] += len(target)
            total["substitutions"] += substitutions
            total["deletions"] += deletions
            total["insertions"] += insertions
            case[key + "_errors"] = substitutions + deletions + insertions
        cases.append(case)
    for total in totals.values():
        errors = total["substitutions"] + total["deletions"] + total["insertions"]
        total["errors"] = errors
        total["cer"] = errors / total["reference_characters"]
    return {"sample_frames": len(cases), "processed_frames": len(frames),
            "counts": counts, "metrics": totals, "cases": sorted(cases, key=lambda case: case["frame"])}


def reference_cues(reference: dict) -> list[str]:
    """Derive distinct appearances from the labeled snapshots, without consulting OCR."""
    cues = []
    last_seen = {}
    objective_frames = set(reference["objective_frame_indices"])
    for index, rows in sorted(reference["frames"].items(), key=lambda item: int(item[0])):
        frame_cues = []
        index = int(index)
        for line_index, text in enumerate(rows):
            is_objective = index in objective_frames and line_index == len(rows) - 1
            if not frame_cues or is_objective or _REFERENCE_SPEAKER.match(text):
                frame_cues.append(text)
            else:
                frame_cues[-1] += " " + text
        for text in frame_cues:
            # The frozen snapshots can show one cue several times, including in overlapping pairs.
            if text not in last_seen or index - last_seen[text] > reference["fps"] * 8:
                cues.append(text)
            last_seen[text] = index
    return cues


def score_transcript(reference: dict, raw: list[dict], min_confidence: int) -> dict:
    expected = reference_cues(reference)
    segments = stitch_lines(raw, reference["fps"], min_confidence, preserve_ocr_text=True)
    observed = [segment["text"] for segment in segments]
    metrics = {}
    for key in ("strict", "alphanumeric"):
        alnum = key == "alphanumeric"
        truth = canonical(" ".join(expected), alnum)
        output = canonical(" ".join(observed), alnum)
        s, d, i = edits(truth, output)
        metrics[key] = {"reference_characters": len(truth), "substitutions": s, "deletions": d,
                        "insertions": i, "errors": s + d + i, "cer": (s + d + i) / len(truth)}
    return {
        "mode": "Offline transcript, selected raw strings without name or punctuation restoration",
        "reference_scope": "Cues observed in the frozen annotated sample, not exhaustive annotation of every appearance",
        "min_confidence": min_confidence,
        "reference_cues": len(expected),
        "recognized_cues": len(observed),
        "metrics": metrics,
        "reference_text": expected,
        "segments": segments,
    }


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("reference", type=Path)
    parser.add_argument("raw", type=Path)
    parser.add_argument("--transcript", action="store_true", help="score raw rows after offline temporal stitching")
    parser.add_argument("--min-confidence", type=int, default=55)
    args = parser.parse_args()
    reference_bytes = args.reference.read_bytes()
    reference = json.loads(reference_bytes)
    raw_bytes = args.raw.read_bytes()
    samples = [json.loads(line) for line in raw_bytes.splitlines() if line.strip()]
    score_frames = score(reference, samples)
    report = score_transcript(reference, samples, args.min_confidence) if args.transcript else score_frames
    report["reference_sha256"] = sha256(reference_bytes).hexdigest()
    report["input_sha256"] = sha256(raw_bytes).hexdigest()
    print(json.dumps(report, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
