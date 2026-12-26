"""Offline checks with synthetic labels, detections and generated PCM."""

import io
import json
import random
import subprocess
import tempfile
import unittest
import wave
from pathlib import Path

from sound_nights import NightReview, summarize


def detection(kind, start, end):
    return {"kind": kind, "interval": {"startMs": start, "endMs": end}}


def review(labels, usable=range(6)):
    rows = io.StringIO("kind,start_ms,end_ms\n" + labels)
    night = NightReview(rows, 6000, 975)
    for index in usable:
        night.observe(index * 975)
    return night


class NightTests(unittest.TestCase):
    def test_local_wav(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            labels = root / "private-labels.csv"
            labels.write_text("kind,start_ms,end_ms\nreviewed,0,31200\n", encoding="utf-8")
            command = [
                "uv", "run", "--offline", "--python", "3.12",
                str(Path(__file__).with_name("check-sounds.py")),
            ]
            # Cover background warm-up and a tail shorter than a full window.
            block = random.Random(1).randbytes(15_600 * 2)
            for name, first in [("private-full", block), ("private-gap", bytes(len(block)))]:
                path = root / (name + ".wav")
                with wave.open(str(path), "wb") as audio:
                    audio.setparams((1, 2, 16_000, 0, "NONE", "not compressed"))
                    audio.writeframes(first + block * 31 + bytes(800))
                command.extend(["--night", str(path), str(labels)])
            result = subprocess.run(command, capture_output=True, text=True, check=True)
            self.assertNotIn("private-", result.stdout + result.stderr)
            report = json.loads(result.stdout)
            self.assertEqual(report["complete_nights"], 1)
            full, gap = report["nights"]
            self.assertEqual(full["duration_ms"], 31_225)
            self.assertEqual(full["complete_window_ms"], 31_200)
            self.assertEqual(full["reviewed_usable_ms"], 31_200)
            self.assertEqual(gap["usable_ms"], 30_225)
            self.assertEqual(report["false_events_per_night"], full["false_events"])

    def test_partial_coverage(self):
        night = review("reviewed,0,2925\nreviewed,3900,6000\n", [0, 2, 3, 4, 5])
        result = night.compare([
            detection("coughing", 0, 975),
            detection("snoring", 0, 2925),  # spans a microphone gap
            detection("talking", 2925, 4875),  # spans unreviewed time
            detection("noise", 3900, 4875),
        ])
        self.assertEqual(result["usable_ms"], 4875)
        self.assertEqual(result["reviewed_usable_ms"], 3900)
        self.assertEqual(result["false_events"], {"snoring": 0, "talking": 0, "coughing": 1})
        self.assertEqual(result["excluded_events"], 2)
        self.assertIsNone(summarize([result])["false_events_per_night"])

    def test_matches_once_by_kind_and_time(self):
        night = review("reviewed,0,6000\ncoughing,975,3900\n")
        result = night.compare([
            detection("coughing", 0, 975),  # merely touches the label
            detection("coughing", 975, 1950),
            detection("coughing", 2925, 3900),  # the label was already matched
            detection("talking", 975, 2925),  # wrong kind
        ])
        self.assertEqual(result["false_events"], {"snoring": 0, "talking": 1, "coughing": 2})
        clean = review("reviewed,0,6000\n").compare([])
        partial = review("reviewed,0,2000\n").compare([detection("coughing", 0, 975)])
        report = summarize([clean, partial, result])
        self.assertEqual(report["complete_nights"], 2)
        self.assertEqual(report["false_events_per_night"], {"snoring": 0, "talking": 0.5, "coughing": 1})

    def test_requires_explicit_review(self):
        for rows in [
            "",
            "coughing,0,975\n",
            "reviewed,0,975\ntalking,900,1000\n",
            "reviewed,0,6001\n",
            "reviewed,0,6000\nunknown,0,975\n",
            "reviewed,0,6000\nreviewed,1,1000\n",
            "reviewed,0,6000\ncoughing,1,1000\ncoughing,200,600\n",
        ]:
            with self.subTest(rows=rows), self.assertRaises(ValueError):
                review(rows)


if __name__ == "__main__":
    unittest.main()
