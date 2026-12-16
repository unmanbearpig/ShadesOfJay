"""40-second, 120 BPM electronic score and Russian formant English voice."""

import numpy as np
from scipy.io import wavfile
from scipy.signal import resample_poly, butter, sosfilt
from robot import speak, lib

lib.espeak_SetParameter(1, 120, 0)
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
# Russian voice, explicit stress and voiced endings for English words.
# Keep the script alongside its eSpeak pronunciation for the edit.
lines = [
    (0.12, "Five percent downloaded.", "[[f'Ajv pE#rs'Ent d'Aunl,oudId]]."),
    (2.58, "Play while it downloads.", "[[pl'Ej 'uAjl It d'Aunl,oudz]]."),
    (
        5.58,
        "White sections are saved on your device.",
        "[[u'Ajt s'EkSE2nz Ar s'Ejvd on_ j'or dIv'Ajs]].",
    ),
    (
        8.68,
        "Seek ahead. That section downloads first.",
        "[[s'ik E#x'Ed]]. [[z'Et s'EkSE2n_ d'Aunl,oudz f'8rst]].",
    ),
    (
        12.14,
        "Enable automatic downloads on Wi-Fi.",
        "[[In'Ejbl otVm'AtIk d'Aunl,oudz on_ v'Aj f'Aj]].",
    ),
    (15.23, "Save a video as you watch.", "[[s'Ejv E2 v'IdIo Ez ju v'otS;]]."),
    (18.14, "Open chapters.", "[['oupE2n_ tS;'EptE2rz]]."),
    (
        20.3,
        "Select a timestamp to jump ahead.",
        "[[sE#l'Ekt E2 t'Ajmst,Emp tu dZ'Amp E#x'Ed]].",
    ),
    (24.61, "No network.", "[[n'ou n'Etv,ork]]."),
    (26.34, "Play the saved video offline.", "[[pl'Ej zE2 s'Ejvd v'IdIo ofl'Ajn_]]."),
    (30.65, "Select Delete Played.", "[[sE#l'Ekt dIl'it pl'Ejd]]."),
    (32.64, "Review the size.", "[[rIv'ju zE2 s'Ajz]]."),
    (34.4, "Confirm.", "[[kVnf'8rm]]."),
    (36.8, "Shades of Jay. For Android.", "[[S'Ejdz ov dZ'Ej]]. [[for 'Androjt]]."),
]
bed_gain = np.ones(len(music))
speech = np.zeros_like(music)
for idx, (at, script, phones) in enumerate(lines):
    speak(phones, "spoken.wav", phonemes=True)
    r, v = wavfile.read("spoken.wav")
    v = resample_poly(v.astype(float), R, r)
    v = sosfilt(butter(2, [105, 8500], fs=R, btype="band", output="sos"), v)
    real = np.flatnonzero(abs(v) > 220)
    v = v[max(0, real[0] - 640) : real[-1] + 750]
    end = at + len(v) / R
    print(script, round(at, 2), round(end, 2))
    if end > (lines[idx + 1][0] if idx + 1 < len(lines) else 40) - 0.08:
        raise ValueError("Voice cue overlaps the next cut")
    # Lower the score under speech, with a short look-ahead and a smooth release.
    start = round(at * R)
    stop = start + len(v)
    left = max(0, start - round(0.1 * R))
    right = min(len(music), stop + round(0.22 * R))
    envelope = np.interp(
        np.arange(left, right), [left, start, stop, right], [1, 0.77, 0.77, 1]
    )
    bed_gain[left:right] = np.minimum(bed_gain[left:right], envelope)
    v += 0.23 * sosfilt(butter(2, [1700, 4300], fs=R, btype="band", output="sos"), v)
    v *= 1 + 0.085 * np.sin(2 * np.pi * 67 * np.arange(len(v)) / R)
    v = 0.49 * np.tanh(v / (np.std(v) * 2.7))
    speech[start:stop] += v[:, None]
music *= bed_gain[:, None]
music += speech
music[-48000:] *= np.linspace(1, 0, 48000)[:, None]
wavfile.write("mix.wav", R, (np.tanh(music) * 30900).astype("int16"))
