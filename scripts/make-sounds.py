#!/usr/bin/env python3
"""Generates every sound of the Android app, so that no recording needs a license.

Needs numpy and ffmpeg. Lullabies are built from whole waves over their length, so they repeat
without a gap.
"""

import subprocess
import sys
from pathlib import Path

import numpy as np

RATE = 32_000
SECONDS = 48
COUNT = RATE * SECONDS
FOLDER = Path(__file__).parent.parent / "apps/android/app/src/main/res/raw"
RANDOM = np.random.default_rng(20)
TIME = np.arange(COUNT) / RATE


def make_noise(shape):
    """Noise whose loudness at a frequency in Hz is given by `shape`."""
    frequencies = np.fft.rfftfreq(COUNT, 1 / RATE)
    loudness = np.zeros_like(frequencies)
    loudness[1:] = shape(frequencies[1:])
    phases = np.exp(2j * np.pi * RANDOM.random(len(frequencies)))
    noise = np.fft.irfft(loudness * phases, COUNT)
    return noise / noise.std()


def band(low, high):
    return lambda f: 1 / np.sqrt(f) / (1 + (low / f) ** 4) / (1 + (f / high) ** 4)


def swell(turns, depth, phase=0.0):
    """A slow wave from 1 - depth to 1 with a whole number of turns."""
    wave = 0.5 + 0.5 * np.sin(2 * np.pi * (turns * TIME / SECONDS + phase))
    return 1 - depth + depth * wave


def add_around(sound, start, piece):
    """Adds a piece that continues at the beginning when it passes the end."""
    np.add.at(sound, (start + np.arange(len(piece))) % COUNT, piece)


def make_brown():
    return make_noise(lambda f: 1 / f / (1 + (25 / f) ** 4))


def make_rain():
    sound = make_noise(band(500, 7_000)) * swell(5, 0.2)
    for _ in range(SECONDS * 28):
        length = int(RATE * RANDOM.uniform(0.004, 0.02))
        pitch = RANDOM.uniform(900, 3_200)
        moment = np.arange(length) / RATE
        drop = np.sin(2 * np.pi * pitch * moment) * np.exp(-moment * 5 / moment[-1])
        add_around(sound, RANDOM.integers(COUNT), drop * RANDOM.exponential(1.1))
    return sound


def make_sea():
    waves = swell(5, 0.85) ** 2 * swell(3, 0.4, 0.3)
    return (
        make_noise(band(60, 500)) * (0.35 + 0.65 * waves)
        + make_noise(band(700, 4_500)) * 0.55 * np.roll(waves, RATE // 2) ** 1.5
    )


def make_crickets():
    sound = make_noise(band(200, 2_500)) * 0.12
    for pitch, period, loudness in ((4_150, 0.8, 1.0), (4_480, 1.2, 0.55), (3_900, 1.6, 0.35)):
        for chirp in range(int(SECONDS / period)):
            if RANDOM.random() < 0.12:
                continue
            for pulse in range(3):
                moment = np.arange(int(RATE * 0.03)) / RATE
                tone = np.sin(2 * np.pi * pitch * moment) * np.sin(np.pi * moment / 0.03) ** 2
                start = int((chirp * period + pulse * 0.045) * RATE)
                add_around(sound, start, tone * loudness)
    return sound


def make_thunder():
    sound = make_noise(band(400, 5_000)) * 0.45
    rumble = make_noise(band(28, 130))
    for start, length, loudness in ((6, 9, 1.0), (22, 11, 0.7), (37, 8, 0.85)):
        moment = np.arange(int(length * RATE)) / RATE
        rise = 1 - np.exp(-moment / 0.7)
        fall = np.exp(-moment / (length / 5)) * np.minimum(1, (length - moment) / 1.5)
        piece = rumble[: len(moment)] * rise * fall
        add_around(sound, start * RATE, piece * 3 * loudness)
        rumble = np.roll(rumble, -len(moment))
    return sound


def make_chime():
    moment = np.arange(6 * RATE) / RATE
    sound = np.zeros_like(moment)
    notes = ((0, 587), (0.45, 740), (0.9, 880), (1.35, 1_175), (2.6, 880), (3.05, 740), (3.5, 880))
    overtones = ((1, 1, 1.1), (2, 0.35, 0.7), (3.01, 0.18, 0.4), (4.2, 0.08, 0.25))
    for start, pitch in notes:
        since = np.maximum(moment - start, 0)
        for multiple, loudness, fade in overtones:
            tone = np.sin(2 * np.pi * pitch * multiple * since)
            sound += loudness * tone * np.exp(-since / fade) * (1 - np.exp(-since / 0.006))
    return sound * np.minimum(1, (6 - moment) / 0.4)


SOUNDS = {
    "brown_noise": (make_brown, 0.6),
    "chime": (make_chime, 0.95),
    "crickets": (make_crickets, 0.5),
    "distant_thunder": (make_thunder, 0.8),
    "night_sea": (make_sea, 0.7),
    "rain_on_leaves": (make_rain, 0.7),
}


def main():
    names = sys.argv[1:] or SOUNDS
    FOLDER.mkdir(parents=True, exist_ok=True)
    for name in names:
        make, peak = SOUNDS[name]
        sound = make()
        sound = sound / np.abs(sound).max() * peak
        command = ["ffmpeg", "-v", "error", "-y", "-f", "f32le", "-ar", str(RATE), "-ac", "1"]
        output = ["-i", "-", "-c:a", "libvorbis", "-q:a", "3", str(FOLDER / f"{name}.ogg")]
        subprocess.run(command + output, input=sound.astype("<f4").tobytes(), check=True)


if __name__ == "__main__":
    main()
