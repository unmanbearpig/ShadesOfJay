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
for start, end, script in lines:
    samples, rate = voice.create(script, voice="bm_george", speed=1.04, lang="en-gb")
    assert rate == 24000
    n = int((end - start - 0.18) * rate)
    print(start, round(len(samples) / rate, 2), round(len(samples) / n, 2), flush=True)
    if len(samples) > n:
        samples, _ = voice.create(
            script, voice="bm_george", speed=1.04 * len(samples) / n, lang="en-gb"
        )
    if len(samples) > n:
        samples = np.interp(
            np.linspace(0, len(samples) - 1, n), np.arange(len(samples)), samples
        )
    samples[-240:] *= np.linspace(1, 0, 240)
    i = int((start + 0.08) * rate)
    track[i : i + len(samples)] = samples / np.abs(samples).max() * 0.88
sf.write("speech.wav", track, 24000)
