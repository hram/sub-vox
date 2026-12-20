import unittest

from stitch_video_lines import stitch_lines


def row(text, y, objective=False, confidence=92):
    return {"text": text, "y": y, "h": 18, "objective": objective, "confidence": confidence}


def frames(*rows):
    return [{"time": 4800 + index / 4, "lines": lines} for index, lines in enumerate(rows)]


class StitchVideoLinesTest(unittest.TestCase):
    def test_wraps_one_speaker_and_keeps_simultaneous_dialogue_and_objective(self):
        on_screen = [
            row("Мэнди: Как ты думаешь,", 560),
            row("что теперь делать?", 594),
            row("Джейсон: Хороший вопрос.", 632),
            row("Прочистите раковину.", 683, objective=True),
        ]
        cues = stitch_lines(frames(on_screen, on_screen), 4, 55)
        self.assertEqual(
            [cue["text"] for cue in cues],
            ["Мэнди: Как ты думаешь,\nчто теперь делать?", "Джейсон: Хороший вопрос.", "Прочистите раковину."],
        )
        self.assertEqual([cue["objective"] for cue in cues], [False, False, True])

    def test_rejects_high_confidence_fragments_without_losing_the_complete_command(self):
        command = row("Следуйте за Мэнди.", 683, objective=True)
        partial = row("Следуйте за", 683, objective=True)
        false_label = row("СИГАРА МАС!10", 489)
        cues = stitch_lines(frames([command], [command], [], [], [], [partial, false_label], [partial]), 4, 55)
        self.assertEqual([cue["text"] for cue in cues], ["Следуйте за Мэнди."])

    def test_does_not_merge_a_short_reply_with_a_later_longer_one(self):
        cues = stitch_lines(frames(
            [row("Джейсон: Мэнди...", 632)],
            [row("Джейсон: Мэнди...", 632)],
            [row("Джейсон: Мэнди, не перегибай палку.", 632)],
            [row("Джейсон: Мэнди, не перегибай палку.", 632)],
        ), 4, 55)
        self.assertEqual(len(cues), 2)

    def test_repairs_a_clipped_name_from_repeated_recognized_speaker_labels(self):
        samples = frames(
            [row("Мэнди: Привет.", 632)],
            [row("Мэнди: Как дела?", 632)],
            [row("Мэнди: Ну что?", 632)],
            [row("энди: Ты врешь.", 632)],
        )
        cues = stitch_lines(samples, 4, 55)
        self.assertEqual(cues[-1]["text"], "Мэнди: Ты врешь.")
        raw_cues = stitch_lines(samples, 4, 55, preserve_ocr_text=True)
        self.assertEqual(raw_cues[-1]["text"], "энди: Ты врешь.")


if __name__ == "__main__":
    unittest.main()
