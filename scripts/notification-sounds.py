#!/usr/bin/env python3
"""Writes the notification sounds for both apps, synthesized here so they carry no licence.

iOS:     ios/Frigate/Resources/Sounds/<name>.caf  (IMA4, as UNNotificationSound plays it)
Android: android/app/src/main/res/raw/notification_<name>.m4a  (AAC, which every Android version plays)

Needs numpy and afconvert (macOS). Run from anywhere: python3 scripts/notification-sounds.py
"""
import os
import subprocess
import tempfile
import wave

import numpy as np

RATE = 44100
ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
IOS = os.path.join(ROOT, "ios", "Frigate", "Resources", "Sounds")
ANDROID = os.path.join(ROOT, "android", "app", "src", "main", "res", "raw")


def silence(seconds):
    return np.zeros(int(RATE * seconds))


def bell(freq, seconds, decay=3.0, partials=((1, 1.0), (2.0, 0.45), (2.76, 0.25), (5.4, 0.1))):
    """A struck bell: a few inharmonic partials, the higher ones dying away sooner."""
    t = np.arange(int(RATE * seconds)) / RATE
    out = np.zeros_like(t)
    for ratio, amp in partials:
        out += amp * np.sin(2 * np.pi * freq * ratio * t) * np.exp(-decay * ratio ** 0.7 * t)
    attack = np.minimum(t / 0.004, 1)
    return out * attack


def beep(freq, seconds, fade=0.012):
    t = np.arange(int(RATE * seconds)) / RATE
    env = np.minimum(np.minimum(t / fade, 1), np.minimum((seconds - t) / fade, 1))
    return (np.sin(2 * np.pi * freq * t) + 0.25 * np.sin(2 * np.pi * freq * 2 * t)) * env


def mix(*parts):
    """Layers (offset seconds, samples) into one track."""
    length = max(int(RATE * off) + len(p) for off, p in parts)
    out = np.zeros(length)
    for off, p in parts:
        start = int(RATE * off)
        out[start:start + len(p)] += p
    return out


def marimba(freq, seconds):
    """A soft mallet: a warm fundamental, a faint overtone two octaves up that fades at once."""
    return bell(freq, seconds, decay=3.5, partials=((1, 1.0), (4.0, 0.08), (2.0, 0.05)))


SOUNDS = {
    # Three warm notes rising, like a marimba: the friendly one.
    "soft": mix((0, marimba(523.3, 1.0)), (0.13, marimba(659.3, 1.0)), (0.26, marimba(784.0, 1.2))),
    # Two rising bell notes.
    "chime": mix((0, bell(659.3, 1.4)), (0.16, bell(987.8, 1.3))),
    # Ding-dong, as a doorbell.
    "doorbell": mix((0, bell(523.3, 1.6, decay=2.2)), (0.45, bell(415.3, 1.8, decay=2.0))),
    # One short, clear note.
    "ping": bell(1046.5, 0.8, decay=5.0, partials=((1, 1.0), (2.0, 0.25), (3.0, 0.08))),
    # Three quick soft beeps.
    "pulse": np.concatenate([np.concatenate([beep(587.3, 0.09), silence(0.08)]) for _ in range(3)]),
    # Two tones up and down, urgent without being harsh.
    "siren": np.concatenate([np.concatenate([beep(659.3, 0.16), beep(493.9, 0.16)]) for _ in range(4)]),
}


def write_wav(path, samples):
    samples = samples / np.max(np.abs(samples)) * 0.8
    samples = np.concatenate([samples, silence(0.05)])
    with wave.open(path, "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(RATE)
        w.writeframes((samples * 32767).astype("<i2").tobytes())


def main():
    os.makedirs(IOS, exist_ok=True)
    os.makedirs(ANDROID, exist_ok=True)
    with tempfile.TemporaryDirectory() as tmp:
        for name, samples in SOUNDS.items():
            wav = os.path.join(tmp, name + ".wav")
            write_wav(wav, samples)
            subprocess.run(["afconvert", "-f", "caff", "-d", "ima4", wav, os.path.join(IOS, name + ".caf")], check=True)
            subprocess.run(["afconvert", "-f", "m4af", "-d", "aac", "-b", "96000", wav,
                            os.path.join(ANDROID, "notification_" + name + ".m4a")], check=True)
            print(name, f"{len(samples) / RATE:.2f} s")


if __name__ == "__main__":
    main()
