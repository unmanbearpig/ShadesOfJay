"""Soft electric piano and sustained strings for the walkthrough."""

import numpy as np
from scipy.io.wavfile import write
import sys

rate = 48000
audio = np.zeros((48 * rate, 2))


def note(start, midi, length, pan, gain, pad=False):
    i = int(start * rate)
    t = np.arange(min(len(audio) - i, int(length * rate))) / rate
    p = 2 * np.pi * 440 * 2 ** ((midi - 69) / 12) * t
    if pad:
        sig = (np.sin(p) + 0.6 * np.sin(1.002 * p) + 0.23 * np.sin(2 * p)) * np.sin(
            np.pi * t / length
        ) ** 1.5
    else:
        sig = (
            np.sin(p + 0.49 * np.sin(2 * p) * np.exp(-3 * t))
            * np.exp(-1.6 * t)
            * (1 - np.exp(-120 * t))
        )
    audio[i : i + len(t)] += gain * sig[:, None] * np.sqrt([1 - pan, 1 + pan])


for i, chord in enumerate(
    [
        [38, 57, 61, 66, 76],
        [33, 52, 59, 64, 73],
        [35, 54, 57, 62, 73],
        [31, 50, 57, 62, 71],
    ]
    * 2
):
    for j, n in enumerate(chord):
        note(i * 6, n, 7, 0.2 * (-1) ** j, 0.056, True)
    for j, k in enumerate([0, 2, 3, 4, 1, 3, 2, 3]):
        if i == 7 and j > 3:
            break
        note(
            i * 6 + j * 0.75,
            chord[k],
            3.8,
            0.34 * (-1) ** j,
            0.18 if j % 4 == 0 else 0.105,
        )
audio[-96000:] *= np.linspace(1, 0, 96000)[:, None]
write(sys.argv[1], rate, (audio * 30000).astype("int16"))
