"""Render original narration locally with Kokoro ONNX v1."""

from kokoro_onnx import Kokoro
from pathlib import Path
import numpy as np
import soundfile as sf

import onnxruntime as ort

options = ort.SessionOptions()
options.intra_op_num_threads = 3
session = ort.InferenceSession(
    "kokoro-v1.0.int8.onnx", options, providers=["CPUExecutionProvider"]
)
voice = Kokoro.from_session(session, "voices-v1.0.bin")
track = np.zeros(48 * 24000)
lines = [
    (float(a), float(b), script)
    for a, b, script in (
        line.split("|")
        for line in Path(__file__).with_name("guide-lines.txt").read_text().splitlines()
    )
]


def accented_english(script):
    # Approximate Russian-accented English in the synthesizer's IPA inventory.
    phones = voice.tokenizer.phonemize(script, lang="en-us")
    for source, target in [
        ("ɚɹ", "ər"),
        ("ɚ", "ər"),
        ("ɹ", "r"),
        ("ɾ", "t"),
        ("ɜː", "ɛr"),
        ("oʊ", "ɔ"),
        ("æ", "ɛ"),
        ("ʌ", "a"),
        ("ɑː", "ɑ"),
        ("ɔː", "ɔ"),
        ("ᵻ", "ɪ"),
        ("w", "v"),
        ("ðə", "də"),
        ("ð", "z"),
        ("tʃ", "ʧ"),
        ("ː", ""),
    ]:
        phones = phones.replace(source, target)
    return phones


for start, end, script in lines:
    script = accented_english(script)
    samples, rate = voice.create(script, voice="am_onyx", speed=1.04, is_phonemes=True)
    assert rate == 24000
    n = int((end - start - 0.18) * rate)
    print(start, round(len(samples) / rate, 2), round(len(samples) / n, 2), flush=True)
    if len(samples) > n:
        samples, _ = voice.create(
            script, voice="am_onyx", speed=1.04 * len(samples) / n, is_phonemes=True
        )
    if len(samples) > n:
        samples = np.interp(
            np.linspace(0, len(samples) - 1, n), np.arange(len(samples)), samples
        )
    samples[-240:] *= np.linspace(1, 0, 240)
    i = int((start + 0.08) * rate)
    track[i : i + len(samples)] = samples / np.abs(samples).max() * 0.88
sf.write("speech.wav", track, 24000)
