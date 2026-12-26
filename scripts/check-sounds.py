#!/usr/bin/env python3
# /// script
# requires-python = ">=3.12"
# dependencies = ["ai-edge-litert==2.2.0", "numpy==2.3.5", "scipy==1.17.0"]
# ///
"""Run the bundled sound model and Morpheus event rules on the ESC-10 clips in sound-clips.csv."""

import argparse
import csv
import hashlib
import io
import json
import subprocess
import sys
import urllib.request
import wave
from collections import Counter
from pathlib import Path

import numpy as np
from ai_edge_litert.interpreter import Interpreter
from scipy.signal import resample_poly

ROOT = Path(__file__).resolve().parents[1]
MANIFEST = Path(__file__).with_name("sound-clips.csv")
MODEL = ROOT / "apps/android/app/src/main/assets/yamnet.tflite"
REVISION = "33c8ce9eb2cf0b1c2f8bcf322eb349b6be34dbb6"
BASE = f"https://raw.githubusercontent.com/karolpiczak/ESC-50/{REVISION}/audio/"
RATE = 16_000
SAMPLES = 15_600
KINDS = ("snoring", "coughing", "talking")


def read_clip(row, folder):
    name = row["filename"]
    if folder:
        data = (folder / name).read_bytes()
    else:
        with urllib.request.urlopen(BASE + name, timeout=30) as response:
            data = response.read()
    if hashlib.sha256(data).hexdigest() != row["sha256"]:
        raise ValueError(f"{name} does not match the published SHA-256")
    with wave.open(io.BytesIO(data), "rb") as audio:
        if audio.getparams()[:4] != (1, 2, 44_100, 220_500):
            raise ValueError(f"Unexpected audio format or length in {name}")
        pcm = np.frombuffer(audio.readframes(audio.getnframes()), dtype="<i2")
    # Simulate the phone's 16-bit mono input, rounding only after resampling.
    samples = resample_poly(pcm.astype(np.float64), RATE, 44_100)
    return np.clip(np.rint(samples), -32768, 32767).astype(np.int16)


def judge(model, pcm):
    # Mirror SoundReader.measureLevel and SoundModel.judge. All-zero buffers mean no input.
    windows = []
    for start in range(0, len(pcm) - SAMPLES + 1, SAMPLES):
        block = pcm[start : start + SAMPLES]
        if not block.any():
            continue
        samples = (block.astype(np.float32) - np.float32(block.mean())) / 32768
        power = np.mean(samples * samples, dtype=np.float64)
        level = 10 * np.log10(power + 1e-10)
        peak = np.max(np.abs(samples))
        if peak > 0:
            samples *= 0.5 / peak
        model.set_tensor(model.get_input_details()[0]["index"], samples)
        model.invoke()
        scores = model.get_tensor(model.get_output_details()[0]["index"])
        if scores.shape != (1, 521):
            raise ValueError("Expected 521 YAMNet scores")
        windows.append(
            {
                "at_ms": start * 1000 // RATE,
                "level": level,
                "scores": scores[0].tolist(),
            }
        )
    if not windows:
        raise ValueError("No audio to evaluate")
    return {"duration_ms": len(pcm) * 1000 // RATE, "windows": windows}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--clips", type=Path, help="read the original WAVs here instead of downloading"
    )
    args = parser.parse_args()
    with MANIFEST.open(newline="", encoding="utf-8") as file:
        rows = list(csv.DictReader(file))
    if len({r["source"] for r in rows}) != len(rows) or not rows:
        raise ValueError("Expected distinct source recordings in the manifest")
    print(
        "YAMNet SHA-256",
        hashlib.sha256(MODEL.read_bytes()).hexdigest(),
        file=sys.stderr,
    )
    model = Interpreter(model_path=str(MODEL), num_threads=1)
    model.allocate_tensors()
    clips = [judge(model, read_clip(row, args.clips)) for row in rows]
    result = subprocess.run(
        [
            "cargo",
            "run",
            "--locked",
            "--quiet",
            "-p",
            "morpheus-replay",
            "--example",
            "sound_clips",
        ],
        input=json.dumps(clips, allow_nan=False),
        cwd=ROOT,
        text=True,
        stdout=subprocess.PIPE,
        check=True,
    )
    writer = csv.writer(sys.stdout, lineterminator="\n")
    writer.writerow(["filename", "label", "tested_ms", *KINDS])
    for row, clip, events in zip(rows, clips, json.loads(result.stdout), strict=True):
        counts = Counter(event["kind"] for event in events)
        tested_ms = len(clip["windows"]) * SAMPLES * 1000 // RATE
        writer.writerow(
            [row["filename"], row["label"], tested_ms, *(counts[k] for k in KINDS)]
        )


if __name__ == "__main__":
    main()
