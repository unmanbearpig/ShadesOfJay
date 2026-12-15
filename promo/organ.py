"""Industrial dance, pipe organ, rattling links and a rubber duck."""

from music import R, mix, clock, noise, put, tone, swoop, write
import sys
import numpy as np


def pipes(s, notes, d, vol):
    t = clock(d)
    for j, m in enumerate(notes):
        phase = 2 * np.pi * 440 * 2 ** ((m - 69) / 12) * t
        wave = sum(
            np.sin(phase * r + 0.035 * np.sin(27 * t)) / r for r in [1, 2, 3, 4, 6]
        )
        env = np.minimum(1, t * 12) * np.minimum(1, (d - t) * 2.4)
        put(s, vol * wave * env, (-1) ** j * 0.47)
        put(s + 0.17, vol * 0.3 * wave * env, (-1) ** (j + 1) * 0.53)


def toy(s, f, d):
    t = clock(d)
    p = 2 * np.pi * f * (t + 0.045 * np.sin(t / d * np.pi)) + 0.34 * np.sin(199 * t)
    put(
        s,
        0.34
        * np.tanh(2 * np.sin(p) + np.sin(2 * p) + 0.55 * np.sin(3 * p))
        * np.sin(t / d * np.pi) ** 0.6,
    )


for k, root in enumerate([38, 38, 34, 38, 37, 38, 34, 31, 33, 34, 33, 38]):
    s = k * 2
    chord = [root + 12, root + (16 if root in (33, 34) else 15), root + 19, root + 24]
    pipes(s, chord, 2.38, 0.078 if k else 0.122)
    for j in range(16):
        at = s + j * 0.125
        if 1.38 < at < 2.95 or 16.34 < at < 17.92 or at > 23:
            continue
        if j % 4 == 0:
            t = clock(0.44)
            put(
                at,
                0.94
                * np.tanh(
                    1.9 * np.sin(2 * np.pi * (48 * t + 2.7 * (1 - np.exp(-58 * t))))
                )
                * np.exp(-8 * t),
            )
        if j in [4, 12]:
            t = clock(0.32)
            put(at, 0.55 * noise(t, [750, 9500]) * np.exp(-16 * t))
            put(at + 0.055, 0.19 * noise(t, [1100, 6800]) * np.exp(-10 * t), -0.42)
        if j % 4 == 2 or j in [7, 15]:
            t = clock(0.18)
            put(at, 0.16 * noise(t, [6300, 14800]) * np.exp(-25 * t), 0.39 * (-1) ** j)
        if j % 4:
            tone(
                at,
                root + (12 if j in [3, 7, 14] else 0),
                0.124,
                0.35 if j % 2 == 0 else 0.21,
            )
        if j in [2, 6, 10, 13, 15] and k in [2, 3, 4, 5, 9, 10]:
            tone(
                at,
                chord[[2, 3, 1, 2, 1][[2, 6, 10, 13, 15].index(j)]] + 12,
                0.25,
                0.16,
                -0.24,
                2,
            )
for at in range(3, 24, 3):
    t = clock(0.28)
    put(at - 0.26, 0.32 * noise(t, [310, 5400]) * np.sin(t / 0.28 * np.pi) ** 2)
    for j in range(4):
        t = clock(0.19)
        put(
            at - 0.11 + 0.039 * j,
            sum(np.sin(6.283 * f * t) for f in [1683 + j * 188, 3050 + j * 37, 4889])
            * 0.093
            * np.exp(-28 * t),
            0.45 * (-1) ** j,
        )
for at in [1.46, 7.01, 13.36, 16.39, 19.4, 21.05]:
    t = clock(0.12)
    put(at, 0.63 * noise(t, [850, 13600]) * np.exp(-52 * t))
    swoop(at, 318, 54, 0.17, 0.41)
for at, f, d in [
    (1.55, 560, 0.21),
    (1.86, 710, 0.27),
    (2.37, 349, 0.39),
    (7.08, 690, 0.25),
    (9.2, 430, 0.24),
    (15.18, 560, 0.18),
    (15.43, 520, 0.21),
    (16.6, 846, 0.16),
    (16.85, 642, 0.16),
    (17.12, 418, 0.43),
    (23.38, 559, 0.31),
]:
    toy(at, f, d)
mix *= np.minimum(1, (24 - clock(24))[:, None] * 5)
write(sys.argv[1], R, (np.tanh(mix * 1.28) * 29100).astype("int16"))
