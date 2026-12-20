#!/usr/bin/env python3
"""Run sub-vox subtitle recognition over a video and save distinct subtitles with timecodes.

The recognition itself is delegated to the sub-vox JVM core (profile gta6, hysteresis mask and
Tesseract rus.traineddata) via the `:app:videoOcrCli` Gradle task. This script only extracts
sampled frames through ffmpeg and groups consecutive identical/subtitle OCR readings.
"""

from __future__ import annotations

import argparse
import json
import os
import re
import shutil
import subprocess
import sys
from difflib import SequenceMatcher
from pathlib import Path
from stitch_video_lines import stitch_lines

DEFAULT_REGION = "0.09375,0.80,0.7664,0.189"


def find_ffmpeg(explicit: str | None) -> str:
    candidates = [explicit, os.environ.get("FFMPEG"), os.environ.get("FFMPEG_BIN"), shutil.which("ffmpeg")]
    for candidate in candidates:
        if candidate and Path(candidate).is_file():
            return str(Path(candidate).resolve())
    try:
        import imageio_ffmpeg  # type: ignore

        return imageio_ffmpeg.get_ffmpeg_exe()
    except Exception:
        pass
    raise SystemExit("ffmpeg не найден: передайте --ffmpeg /путь/к/ffmpeg")


def normalize_key(text: str) -> str:
    return "".join(ch.lower() for ch in text if ch.isalnum())


def levenshtein(a: str, b: str) -> int:
    if len(a) < len(b):
        a, b = b, a
    previous = list(range(len(b) + 1))
    for i, ca in enumerate(a, 1):
        current = [i]
        for j, cb in enumerate(b, 1):
            current.append(min(previous[j] + 1, current[j - 1] + 1, previous[j - 1] + (ca != cb)))
        previous = current
    return previous[-1]


def similar(a: str, b: str, gate: dict) -> bool:
    if not a or not b:
        return False
    if a == b:
        return True
    short, long = (a, b) if len(a) <= len(b) else (b, a)
    if len(short) >= 6 and short in long:
        return True
    length = min(len(a), len(b))
    if length < gate["minFuzzyLength"]:
        return False
    limit = min(length // gate["editDistanceDivisor"], gate["maxEditDistance"])
    if max(len(a), len(b)) - length > limit:
        return False
    return levenshtein(a, b) <= limit


SPEAKER_RE = re.compile(r"(?<!\w)([А-ЯЁ][а-яё]+(?:\s+[А-ЯЁ][а-яё]+)?):")


def clean_text(text: str) -> str:
    text = text.replace("\u00a0", " ").strip()
    match = SPEAKER_RE.search(text)
    if match and match.start() > 0:
        text = text[match.start():].strip()
    text = re.sub(r"^[^\w«\"]+", "", text)
    text = re.sub(r"\s*\|\s*", " ", text)
    text = re.sub(r"[\s*_=^`\\|]+$", "", text).strip()
    return text


def is_noise(text: str) -> bool:
    letters = [ch for ch in text if ch.isalpha()]
    if len(letters) < 2:
        return True
    if len(text) <= 4 and text.isupper():
        return True
    if len(letters) / max(1, len(text)) < 0.35:
        return True
    return False


def nearly_same(a: str, b: str, gate: dict) -> bool:
    na, nb = normalize_key(a), normalize_key(b)
    if na == nb:
        return True
    if similar(na, nb, gate):
        return True
    if len(na) >= 12 and len(nb) >= 12:
        if SequenceMatcher(None, na, nb).ratio() >= 0.86:
            return True
    return False


def hms(seconds: float, with_ms: bool = False) -> str:
    seconds = max(0.0, seconds)
    millis = int(round((seconds - int(seconds)) * 1000))
    total = int(seconds)
    if millis >= 1000:
        total += 1
        millis -= 1000
    h, rem = divmod(total, 3600)
    m, s = divmod(rem, 60)
    if with_ms:
        return f"{h:02d}:{m:02d}:{s:02d},{millis:03d}"
    return f"{h:02d}:{m:02d}:{s:02d}"


def read_profile(project_root: Path) -> dict:
    profile = project_root / "app" / "src" / "main" / "assets" / "profiles" / "gta6.json"
    return json.loads(profile.read_text(encoding="utf-8"))


def load_samples(raw_path: Path, step: float) -> list[dict]:
    rows = []
    with raw_path.open(encoding="utf-8") as handle:
        for line in handle:
            line = line.strip()
            if line:
                rows.append(json.loads(line))
    rows.sort(key=lambda row: float(row.get("time", 0.0)))
    deduped: list[dict] = []
    for row in rows:
        if deduped and abs(float(row["time"]) - float(deduped[-1]["time"])) <= step * 0.25:
            if int(row.get("confidence", 0)) > int(deduped[-1].get("confidence", 0)):
                deduped[-1] = row
        else:
            deduped.append(row)
    return deduped


def build_segments(samples: list[dict], fps: float, min_confidence: int, gate: dict) -> list[dict]:
    step = 1.0 / fps
    max_gap = step * 2.5
    segments: list[dict] = []
    current: dict | None = None

    def close() -> None:
        nonlocal current
        if current is None:
            return
        segments.append({
            "start_seconds": round(current["start"], 3),
            "end_seconds": round(current["last_time"] + step, 3),
            "text": current["text"],
            "confidence": current["confidence"],
            "samples": current["count"],
        })
        current = None

    def better_candidate(text: str, confidence: int, segment: dict) -> bool:
        letters = sum(1 for ch in text if ch.isalpha())
        old_letters = sum(1 for ch in segment["text"] if ch.isalpha())
        return confidence > segment["confidence"] or (confidence == segment["confidence"] and letters > old_letters)

    for sample in samples:
        text = clean_text(str(sample.get("text", "")))
        confidence = int(sample.get("confidence", 0))
        key = normalize_key(text)
        if not text or confidence < min_confidence or len(key) < 2 or is_noise(text):
            continue
        time = float(sample["time"])
        if current is not None and time - current["last_time"] <= max_gap and similar(current["key"], key, gate):
            current["last_time"] = time
            current["count"] += 1
            if better_candidate(text, confidence, current):
                current["text"] = text
                current["key"] = key
                current["confidence"] = confidence
            continue
        close()
        current = {
            "start": time,
            "last_time": time,
            "text": text,
            "key": key,
            "confidence": confidence,
            "count": 1,
        }
    close()
    for index, segment in enumerate(segments, 1):
        segment["index"] = index
        segment["start"] = hms(segment["start_seconds"])
        segment["end"] = hms(segment["end_seconds"])
        segment["duration_seconds"] = round(segment["end_seconds"] - segment["start_seconds"], 3)
    return segments


def build_unique(segments: list[dict], gate: dict, exact: bool = False) -> list[dict]:
    unique: list[dict] = []
    for segment in segments:
        found = None
        for item in unique:
            same = (" ".join(item["text"].casefold().split()) == " ".join(segment["text"].casefold().split())
                    if exact else nearly_same(item["text"], segment["text"], gate))
            if same:
                found = item
                break
        if found is None:
            unique.append({
                "text": segment["text"],
                "confidence": segment["confidence"],
                "times": [segment["start"]],
                "timecodes": [segment["start_seconds"]],
            })
        else:
            found["times"].append(segment["start"])
            found["timecodes"].append(segment["start_seconds"])
    return unique


def write_outputs(output_dir: Path, video: Path, region: str, fps: float, min_confidence: int,
                  samples: list[dict], segments: list[dict], unique: list[dict]) -> None:
    output_dir.mkdir(parents=True, exist_ok=True)
    timeline = {
        "video": str(video),
        "region_normalized": [float(part) for part in region.split(",")],
        "fps": fps,
        "min_confidence": min_confidence,
        "recognized_samples": len(samples),
        "segments": segments,
        "unique_dialogues": unique,
    }
    (output_dir / "subtitles_timeline.json").write_text(
        json.dumps(timeline, ensure_ascii=False, indent=2), encoding="utf-8"
    )
    with (output_dir / "subtitles_timeline.txt").open("w", encoding="utf-8") as handle:
        for segment in segments:
            handle.write(f"[{segment['start']} --> {segment['end']}] {segment['text']}\n")
    with (output_dir / "subtitles.srt").open("w", encoding="utf-8") as handle:
        for segment in segments:
            handle.write(f"{segment['index']}\n")
            handle.write(f"{hms(segment['start_seconds'], True)} --> {hms(segment['end_seconds'], True)}\n")
            handle.write(f"{segment['text']}\n\n")
    with (output_dir / "unique_subtitles.txt").open("w", encoding="utf-8") as handle:
        for item in unique:
            text = " ".join(item["text"].splitlines())
            handle.write(f"[{item['times'][0]}] {text}\n")


def build_adaptive_segments(samples: list[dict], fps: float, confidence: int) -> list[dict]:
    segments = stitch_lines(samples, fps, confidence)
    for index, segment in enumerate(segments, 1):
        segment["index"] = index
        segment["start"] = hms(segment["start_seconds"])
        segment["end"] = hms(segment["end_seconds"])
        segment["duration_seconds"] = round(segment["end_seconds"] - segment["start_seconds"], 3)
    return segments


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("video", help="путь к видео")
    parser.add_argument("--output-dir", help="каталог для результатов (по умолчанию рядом с видео)")
    parser.add_argument("--ffmpeg", help="путь к бинарю ffmpeg")
    parser.add_argument("--region", default=DEFAULT_REGION, help="область субтитров x,y,w,h в долях кадра")
    parser.add_argument("--fps", type=float, default=1.0, help="частота извлечения кадров")
    parser.add_argument("--workers", type=int, default=4, help="число потоков ffmpeg")
    parser.add_argument("--ffmpeg-threads", type=int, default=2)
    parser.add_argument("--ocr-threads", type=int, default=4)
    parser.add_argument("--min-confidence", type=int, default=60)
    parser.add_argument("--keep-raw", action="store_true", help="оставить сырые распознавания по кадрам")
    parser.add_argument("--adaptive", action="store_true", help="уточнять область и распознавать отдельные строки")
    args = parser.parse_args()

    video = Path(args.video).expanduser().resolve()
    if not video.is_file():
        raise SystemExit(f"Видео не найдено: {video}")
    project_root = Path(__file__).resolve().parent.parent
    output_dir = Path(args.output_dir).expanduser().resolve() if args.output_dir else video.parent / (video.stem + "_ocr")
    output_dir.mkdir(parents=True, exist_ok=True)
    raw_path = output_dir / "ocr_samples.jsonl"
    ffmpeg = find_ffmpeg(args.ffmpeg)

    env = os.environ.copy()
    env.update({
        "SUBVOX_VIDEO": str(video),
        "SUBVOX_RAW_OUT": str(raw_path),
        "SUBVOX_FFMPEG": ffmpeg,
        "SUBVOX_REGION": args.region,
        "SUBVOX_FPS": str(args.fps),
        "SUBVOX_WORKERS": str(args.workers),
        "SUBVOX_FFMPEG_THREADS": str(args.ffmpeg_threads),
        "SUBVOX_OCR_THREADS": str(args.ocr_threads),
        "SUBVOX_PROJECT_DIR": str(project_root / "app"),
        "SUBVOX_ADAPTIVE_OCR": "1" if args.adaptive else "0",
    })
    gradlew = project_root / "gradlew"
    command = [str(gradlew), ":app:videoOcrCli", "--offline", "-q"]
    print(f"Запуск распознавания: {video}", file=sys.stderr)
    print(f"Область: {args.region}, fps={args.fps}, workers={args.workers}, ocr_threads={args.ocr_threads}", file=sys.stderr)
    subprocess.run(command, cwd=project_root, env=env, check=True)

    profile = read_profile(project_root)
    gate = profile["gate"]
    samples = load_samples(raw_path, 1.0 / args.fps)
    segments = (build_adaptive_segments(samples, args.fps, args.min_confidence) if args.adaptive
                else build_segments(samples, args.fps, args.min_confidence, gate))
    unique = build_unique(segments, gate, exact=args.adaptive)
    write_outputs(output_dir, video, args.region, args.fps, args.min_confidence, samples, segments, unique)
    if not args.keep_raw:
        raw_path.unlink(missing_ok=True)
    print(f"Готово: {len(segments)} сегментов, {len(unique)} уникальных диалогов; результаты в {output_dir}", file=sys.stderr)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
