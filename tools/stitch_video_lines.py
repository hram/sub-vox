"""Stitch post-OCR rows into timecoded subtitles, without dropping simultaneous rows."""

from collections import Counter
from dataclasses import dataclass, field
from difflib import SequenceMatcher
import re
from statistics import median


_SPEAKER = re.compile(r"^([А-ЯЁ][а-яё]+(?: [А-ЯЁа-яё][а-яё]+)?):")
_NAME_PREFIX = re.compile(r"^([А-Яа-яЁё]+(?: [А-Яа-яЁё]+)?):")
_DOUBLE_DOT = re.compile(r"(?<![.?!])\.\.$")


def _key(text: str) -> str:
    return "".join(char for char in text.casefold() if char.isalnum())


def _similarity(first: str, second: str) -> float:
    if first == second:
        return 1.0
    small, large = sorted((first, second), key=len)
    if len(small) < 8 or len(small) < 0.62 * len(large):
        return 0.0
    return SequenceMatcher(None, small, large, autojunk=False).ratio()


@dataclass
class _Row:
    text: str
    confidence: int
    y: int
    height: int
    raw_text: str


@dataclass
class _Track:
    objective: bool
    samples: dict[int, _Row] = field(default_factory=dict)
    counts: Counter = field(default_factory=Counter)

    def add(self, frame: int, row: _Row) -> None:
        self.samples[frame] = row
        self.counts[_key(row.text)] += 1

    def representative(self) -> _Row:
        return max(self.samples.values(), key=lambda row: (
            row.confidence + 3 * min(4, self.counts[_key(row.text)]) + 0.20 * min(70, len(_key(row.text))),
            row.text.endswith((".", "!", "?")),
        ))


def _continuation(parent: _Track, child: _Track) -> int:
    if parent.objective or child.objective or _SPEAKER.match(child.representative().text):
        return 0
    common = parent.samples.keys() & child.samples.keys()
    if len(common) < 0.55 * max(len(parent.samples), len(child.samples)):
        return 0
    vertical_steps = [child.samples[frame].y - parent.samples[frame].y for frame in common]
    typical_height = median(parent.samples[frame].height for frame in common)
    return len(common) if 0.65 * typical_height <= median(vertical_steps) <= 2.8 * typical_height else 0


def _repair_speaker(text: str, names: list[str]) -> str:
    match = _NAME_PREFIX.match(text)
    if not match or match[1] in names or len(match[1]) < 4:
        return text
    alternatives = sorted(
        ((SequenceMatcher(None, match[1].casefold(), name.casefold()).ratio(), name) for name in names),
        reverse=True,
    )
    if not alternatives:
        return text
    score, name = alternatives[0]
    if score >= 0.84 and (len(alternatives) == 1 or score - alternatives[1][0] >= 0.10):
        return name + text[match.end(1):]
    return text


def stitch_lines(
    frames: list[dict], fps: float, min_confidence: int, *, preserve_ocr_text: bool = False,
) -> list[dict]:
    tracks = []
    active = []
    gap = max(2, round(fps * 0.7))
    for index, frame in enumerate(frames):
        active = [track for track in active if index - next(reversed(track.samples)) <= gap]
        for line in frame["lines"]:
            text = " ".join(line["text"].split()).strip(r" |*=^\`")
            if _NAME_PREFIX.match(text.lstrip("-—– ")):
                text = text.lstrip("-—– ")
            text = _DOUBLE_DOT.sub("...", text)
            letters = sum("а" <= char <= "я" or char == "ё" for char in text.lower())
            minimum_letters = 6 if line["objective"] else 2
            if line["confidence"] < min_confidence or letters < minimum_letters or letters < 0.48 * len(text):
                continue
            if text.isupper() and any(char.isdigit() for char in text) and not _SPEAKER.match(text):
                continue
            row = _Row(text, line["confidence"], line["y"], line["h"], line["text"])
            key = _key(text)
            matches = [
                (max(_similarity(key, variant) for variant in track.counts), track)
                for track in active if index not in track.samples and track.objective == line["objective"]
            ]
            score, match = max(matches, default=(0, None), key=lambda item: item[0])
            if score < 0.78:
                match = _Track(line["objective"])
                active.append(match)
                tracks.append(match)
            match.add(index, row)

    tracks = [
        track for track in tracks
        if len(track.samples) >= 2 or track.representative().confidence >= max(75, min_confidence)
    ]
    # A heavily clipped command is sometimes read as a separate, adjacent prefix.
    commands = [(track, _key(track.representative().text)) for track in tracks if track.objective]
    fragments = {
        id(short) for short, first in commands for long, second in commands
        if len(first) >= 7 and len(first) < len(second) and second.startswith(first) and
        max(min(short.samples), min(long.samples)) - min(max(short.samples), max(long.samples)) <= round(fps * 1.25)
    }
    tracks = [track for track in tracks if id(track) not in fragments]
    # Link only lines actually seen together, from top to bottom. A named line starts its own cue.
    links = sorted((
        (score, parent, child)
        for parent, first in enumerate(tracks)
        for child, second in enumerate(tracks)
        if parent != child and (score := _continuation(first, second))
    ), reverse=True)
    next_line = {}
    attached = set()
    for _, parent, child in links:
        if parent not in next_line and child not in attached:
            cursor = child
            while cursor in next_line and cursor != parent:
                cursor = next_line[cursor]
            if cursor != parent:
                next_line[parent] = child
                attached.add(child)

    cues = []
    speaker_counts = Counter(
        match[1] for track in tracks if not track.objective and
        (match := _SPEAKER.match(track.representative().text))
    )
    names = [name for name, count in speaker_counts.items() if count >= 3]
    for index, track in enumerate(tracks):
        if index in attached:
            continue
        combined = [track]
        while index in next_line:
            index = next_line[index]
            combined.append(tracks[index])
        representatives = [item.representative() for item in combined]
        if preserve_ocr_text:
            texts = [row.raw_text for row in representatives]
        else:
            texts = [row.text if track.objective else _repair_speaker(row.text, names) for row in representatives]
            if track.objective and texts[-1].endswith(","):
                texts[-1] = texts[-1][:-1] + "."
        seen = set().union(*(item.samples for item in combined))
        cues.append({
            "start_seconds": frames[min(seen)]["time"],
            "end_seconds": frames[max(seen)]["time"] + 1 / fps,
            "text": "\n".join(texts),
            "confidence": min(row.confidence for row in representatives),
            "samples": len(seen),
            "objective": track.objective,
        })
    return sorted(cues, key=lambda cue: cue["start_seconds"])
