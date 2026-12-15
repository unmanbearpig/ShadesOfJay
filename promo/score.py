"""40-second, 120 BPM electronic score and Russian formant English voice."""

import numpy as np
from scipy.io import wavfile
from scipy.signal import resample_poly, butter, sosfilt
from robot import speak, lib

lib.espeak_SetParameter(1, 126, 0)
R = 48000
music = np.zeros((40 * R, 2))
rng = np.random.default_rng(23)


def add(at, data, pan=0):
    offset = round(at * R)
    count = min(len(data), len(music) - offset)
    music[offset : offset + count] += data[:count, None] * np.sqrt([1 - pan, 1 + pan])


def time(d):
    return np.arange(int(R * d)) / R


def sound(at, note, d, vol, pan=0, mode=0):
    t = time(d)
    p = 2 * np.pi * 440 * 2 ** ((note - 69) / 12) * t
    if mode == 0:
        sig = (
            np.sin(p + 0.65 * np.sin(2 * p) * np.exp(-7 * t)) + 0.13 * np.sin(p * 3.002)
        ) * np.exp(-3 * t)
    elif mode == 1:
        sig = (np.sin(p) + 0.74 * np.sin(p * 1.003) + 0.33 * np.sin(p * 2)) * np.sin(
            np.pi * t / d
        ) ** 1.4
    else:
        sig = np.tanh(1.45 * np.sin(p) + 0.25 * np.sin(p * 2)) * np.exp(-3.6 * t)
    sig *= np.minimum(1, t * 165) * np.minimum(1, (d - t) * 16)
    add(at, vol * sig, pan)


def noise(d, low, high):
    return sosfilt(
        butter(2, [low, high], fs=R, btype="band", output="sos"),
        rng.normal(size=len(time(d))),
    )


# Chord changes, drum rests and pickup notes follow the picture edit.
for bar, bass in enumerate(
    [35, 35, 31, 31, 38, 33, 35, 35, 31, 38, 38, 33, 31, 31, 35, 35, 33, 33, 38, 38]
):
    start = bar * 2
    chord = [bass + 12, bass + (15 if bass == 35 else 16), bass + 19, bass + 26]
    for j, n in enumerate(chord):
        sound(start, n, 2.8, 0.036, (-1) ** j * 0.57, 1)
    for j in range(8):
        at = start + j * 0.25
        if 7.55 < at < 8.5 or 24 <= at < 25.5 or 33.5 <= at < 34.5 or at > 36:
            continue
        if j in (0, 4, 7) and (bar % 2 or j != 7):
            t = time(0.42)
            add(
                at,
                0.31
                * np.sin(2 * np.pi * (49 * t + 2.22 * (1 - np.exp(-50 * t))))
                * np.exp(-10 * t),
            )
            sound(at + 0.04, bass, 0.4, 0.15, mode=2)
        if j in (2, 6) and bar > 0:
            t = time(0.18)
            add(at, 0.119 * noise(0.18, 1200, 8300) * np.exp(-32 * t), 0.18)
        if j % 2 and bar not in [0, 3, 12, 16]:
            t = time(0.15)
            add(
                at,
                0.064 * noise(0.15, 7600, 15100) * np.exp(-49 * t),
                0.4 if j % 4 == 1 else -0.4,
            )
        if j in (1, 3, 6) and bar % 3 != 1:
            n = chord[{1: 2, 3: 1, 6: 3}[j]] + 12
            sound(at, n, 0.75, 0.064, -0.35)
            sound(at + 0.375, n, 0.6, 0.024, 0.6)
for at in [2.5, 8.5, 12, 16.5, 18, 22, 24.5, 26, 30.5, 34.5, 36.5]:
    t = time(0.33)
    add(at - 0.29, noise(0.33, 500, 5800) * np.sin(np.pi * t / 0.33) ** 3 * 0.104, 0.4)
    t = time(0.11)
    add(
        at,
        0.22
        * np.sin(2 * np.pi * (180 * t + 20 * t * np.exp(-42 * t)))
        * np.exp(-51 * t),
    )
for at in [2.35, 7.95, 13.74, 20.29, 21.83, 25.83, 32.34, 34.34]:
    t = time(0.085)
    add(at, 0.2 * noise(0.085, 1100, 6000) * np.exp(-93 * t))
    sound(at, 86, 0.34, 0.075)
for j, n in enumerate((50, 57, 64, 66, 73)):
    sound(36.5 + j * 0.13, n, 2.4, 0.128, 0.18 * (j - 2))
# Phonetic English, spoken by eSpeak NG with the Russian voice.
lines = [
    (0.12, "Файв пэрсэ́нт даунло́удид."),
    (2.58, "Плэй уайл ит даунло́удз."),
    (5.58, "Вайт сэ́кшэнз ар сэйвд он ёр дива́йс."),
    (8.68, "Сик эхэ́д. Зэт сэ́кшэн даунло́удз фёрст."),
    (12.14, "Энэ́йбл о́томатик даунло́удз он вай фай."),
    (15.23, "Сэйв э ви́део эз ю вотч."),
    (18.14, "О́пэн чэ́птэрз."),
    (20.3, "Сэлэ́кт э та́ймстэмп ту джамп эхэ́д."),
    (24.61, "Но́у нэ́творк."),
    (26.34, "Плэй зэ сэйвд ви́део офла́йн."),
    (30.65, "Сэлэ́кт дилит плэйд."),
    (32.64, "Ривью́ зэ сайз."),
    (34.4, "Конфёрм."),
    (36.8, "Шэйдз ов Джэй. Фо́р А́ндройд."),
]
for idx, (at, line) in enumerate(lines):
    speak(line, "spoken.wav")
    r, v = wavfile.read("spoken.wav")
    v = resample_poly(v.astype(float), R, r)
    v = sosfilt(butter(2, [105, 8500], fs=R, btype="band", output="sos"), v)
    real = np.flatnonzero(abs(v) > 220)
    v = v[max(0, real[0] - 640) : real[-1] + 750]
    print(idx, round(at + len(v) / R, 2))
    v *= 1 + 0.125 * np.sin(2 * np.pi * 67 * np.arange(len(v)) / R)
    v = 0.49 * np.tanh(v / (np.std(v) * 2.7))
    add(at, v)
    add(at + 0.074, v * 0.06, -0.42)
music[-48000:] *= np.linspace(1, 0, 48000)[:, None]
wavfile.write("mix.wav", R, (np.tanh(music) * 30900).astype("int16"))
