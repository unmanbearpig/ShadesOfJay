#!/usr/bin/env python3
"""Writes out/music.wav: a quiet synthesized bed for the feature video.

Soft chords, a low root note and a plucked figure with an echo. Numpy only.
"""
import os
import sys
import wave

import numpy as np

SR = 48000
LENGTH = float(sys.argv[1]) if len(sys.argv) > 1 else 58.6
BPM = 96
BEAT = 60 / BPM
BAR = BEAT * 4


def hz(note):
    return 440.0 * 2 ** ((note - 69) / 12)


# Two bars a chord: Fmaj7, Am7, Dm9, Cmaj7 (MIDI notes)
CHORDS = [
    (41, [53, 57, 60, 64]),
    (45, [52, 57, 60, 64]),
    (38, [53, 57, 60, 64]),
    (36, [52, 55, 59, 64]),
]
ARP = [0, 2, 1, 3, 2, 1, 3, 2]

n = int(LENGTH * SR)
t = np.arange(n) / SR
left = np.zeros(n)
right = np.zeros(n)


def add(buf, start, signal):
    a = int(start * SR)
    if a >= n:
        return
    b = min(n, a + len(signal))
    buf[a:b] += signal[:b - a]


chord_len = BAR * 2
k = 0
while k * chord_len < LENGTH:
    root, notes = CHORDS[k % len(CHORDS)]
    start = k * chord_len
    dur = chord_len + 1.6
    tt = np.arange(int(dur * SR)) / SR
    env = np.minimum(1, tt / 1.1) * np.minimum(1, (dur - tt) / 1.6)
    # Pad: each note twice, a little apart in pitch, one to each side
    for i, note in enumerate(notes):
        f = hz(note)
        for side, detune in ((left, 0.9985), (right, 1.0015)):
            wave_ = np.sin(2 * np.pi * f * detune * tt) + 0.18 * np.sin(2 * np.pi * 2 * f * detune * tt + i)
            add(side, start, wave_ * env * 0.055)
    bass = np.sin(2 * np.pi * hz(root) * tt) * env * 0.16
    add(left, start, bass)
    add(right, start, bass)
    # Plucks on the eighth notes, from the third chord on they come in, an octave up
    if k >= 1:
        for step in range(16):
            note = notes[ARP[step % len(ARP)]] + 12
            at = start + step * BEAT / 2
            pt = np.arange(int(1.2 * SR)) / SR
            f = hz(note)
            pluck = (np.sin(2 * np.pi * f * pt) + 0.3 * np.sin(2 * np.pi * 2 * f * pt)) * np.exp(-pt / 0.22) * np.minimum(1, pt / 0.004)
            gain = 0.05 if step % 4 else 0.07
            pan = 0.35 if step % 2 else 0.65
            for echo in range(4):
                g = gain * 0.45 ** echo
                p = pan if echo % 2 == 0 else 1 - pan
                add(left, at + echo * BEAT * 0.75, pluck * g * (1 - p) * 2)
                add(right, at + echo * BEAT * 0.75, pluck * g * p * 2)
    k += 1

# Soften the top with a short moving average, fade in and out
kernel = np.ones(24) / 24
left = np.convolve(left, kernel, mode="same")
right = np.convolve(right, kernel, mode="same")
fade = np.minimum(1, t / 1.5) * np.minimum(1, (LENGTH - t) / 3.5)
stereo = np.stack([left, right], axis=1) * fade[:, None]
stereo *= 0.5 / np.max(np.abs(stereo))

out = os.path.join(os.path.dirname(os.path.abspath(__file__)), "out", "music.wav")
os.makedirs(os.path.dirname(out), exist_ok=True)
with wave.open(out, "wb") as w:
    w.setnchannels(2)
    w.setsampwidth(2)
    w.setframerate(SR)
    w.writeframes((stereo * 32767).astype("<i2").tobytes())
print("wrote", out)
