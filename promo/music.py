"""Original 120 BPM score and motion cues."""

import numpy as np
from scipy.signal import butter, sosfilt
from scipy.io.wavfile import write
import sys

R = 48000
mix = np.zeros((24 * R, 2))
rng = np.random.default_rng(11)


def put(s, a, p=0):
    i = round(s * R)
    n = min(len(a), len(mix) - i)
    if n > 0:
        mix[i : i + n] += a[:n, None] * np.sqrt([1 - p, 1 + p])


def clock(d):
    return np.arange(round(d * R)) / R


def noise(t, f):
    return sosfilt(
        butter(2, f, fs=R, btype="bandpass", output="sos"), rng.normal(size=len(t))
    )


def tone(s, m, d, v, p=0, mode=0):
    t = clock(d)
    f = 440 * 2 ** ((m - 69) / 12)
    a = np.pi * 2 * f * t
    env = np.minimum(t / 0.005, 1) * np.minimum((d - t) / 0.026, 1)
    if mode == 0:
        sig = np.tanh(
            1.8 * np.sin(a + 0.68 * np.exp(-24 * t) * np.sin(2 * a))
            + 0.35 * np.sin(2 * a)
        ) * np.exp(-3 * t)
    if mode == 1:
        sig = (
            np.sin(a + 1.9 * np.exp(-9 * t) * np.sin(a * 2)) + 0.25 * np.sin(a * 2.005)
        ) * np.exp(-6 * t)
    if mode == 2:
        sig = np.tanh(
            1.5 * np.sin(a + 0.13 * np.sin(33 * t))
            + 0.6 * np.sin(a * 2.009)
            + 0.42 * np.sin(a * 3)
        ) * np.exp(-2 * t)
    put(s, v * sig * env, p)


def swoop(s, a, b, d, v):
    t = clock(d)
    put(
        s,
        v
        * np.sin(np.pi * t / d)
        * np.sin(2 * np.pi * (a * t + (b - a) * t * t / (2 * d))),
    )


if __name__ == "__main__":
    for k in range(12):
        start = k * 2
        root = [38, 38, 43, 41, 38, 38, 43, 45, 38, 41, 43, 38][k]
        for j in range(16):
            s = start + j * 0.125 + 0.012 * (j % 2)
            if s > 23.05 or 15.95 < s < 16.96:
                continue
            if j in [0, 3, 6, 10, 14] or (j == 8 and k % 2):
                t = clock(0.36)
                put(
                    s,
                    0.86
                    * np.sin(2 * np.pi * (51 * t + 2.55 * (1 - np.exp(-52 * t))))
                    * np.exp(-12 * t),
                )
            if j in [4, 12] or (k in [2, 5, 8] and j == 15):
                t = clock(0.23)
                put(
                    s,
                    (
                        0.48 * noise(t, [950, 9200])
                        + 0.39 * np.sin(t * 1190) * np.exp(-27 * t)
                    )
                    * np.exp(-17 * t),
                )
                for r in range(3):
                    put(
                        s + 0.009 * r,
                        0.31 * noise(t, [1200, 6400]) * np.exp(-65 * t),
                        0.33 * (r - 1),
                    )
            if j % 2 == 0 or j in [7, 13, 15]:
                t = clock(0.15)
                put(
                    s,
                    noise(t, [7000, 16400])
                    * (0.17 if j % 4 == 2 else 0.09)
                    * np.exp(-t * (19 if j == 14 else 54)),
                    0.4 * (-1) ** j,
                )
            if j in [0, 3, 6, 7, 10, 12, 14]:
                tone(
                    s,
                    root + {0: 0, 3: 12, 6: 0, 7: 10, 10: 7, 12: 0, 14: 12}[j],
                    0.11 if j in [6, 7, 12] else 0.21,
                    0.45,
                )
            if j in [2, 5, 11, 14]:
                for n in [15, 19, 22, 26]:
                    tone(s, root + n, 0.125, 0.087, -0.38, 2)
            motif = (
                {0: 12, 2: 15, 3: 19, 6: 22, 9: 19, 10: 17, 14: 15}
                if k % 2 == 0
                else {1: 19, 4: 17, 7: 15, 10: 12}
            )
            if j in motif and k not in [2, 7, 8, 11]:
                m = root + 12 + motif[j]
                tone(s, m, 0.32, 0.21, 0.22, 1)
                tone(s + 0.1875, m, 0.27, 0.065, -0.55, 1)
    for s in range(3, 24, 3):
        t = clock(0.29)
        put(s - 0.22, 0.23 * noise(t, [550, 5800]) * np.sin(np.pi * t / 0.29) ** 3)
        swoop(s, 305, 77, 0.14, 0.29)
    for s in [0.63, 3.21, 6.75, 9.22, 15.0, 16.5, 18.37, 19.49, 21.17]:
        swoop(s, 340, 1130, 0.092, 0.27)
    for s in [12.27 + j * 0.113 for j in range(7)]:
        t = clock(0.042)
        put(s, 0.41 * noise(t, [1200, 5200]) * np.exp(-95 * t))
        swoop(s, 900, 405, 0.045, 0.16)
    swoop(7.14, 210, 1140, 0.38, 0.17)
    swoop(7.52, 1140, 180, 0.49, 0.14)
    swoop(16.6, 1070, 95, 0.39, 0.32)
    for s in [1.04, 1.25, 15.32, 15.56, 15.83]:
        swoop(s, 490, 245, 0.15, 0.21)
        swoop(s, 735, 367, 0.15, 0.12)
    for s in [8.5, 9, 19.95, 23]:
        for j, n in enumerate([62, 69, 72, 76, 81]):
            tone(s + 0.048 * j, n, 0.76, 0.18, 0.15 * j - 0.3, 1)
    mix *= np.minimum(1, (24 - clock(24))[:, None] * 4)
    write(sys.argv[1], R, (np.tanh(mix * 1.38) * 29200).astype("int16"))
