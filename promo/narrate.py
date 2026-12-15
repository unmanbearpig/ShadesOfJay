"""Render original narration locally with Kokoro ONNX v1."""

from kokoro_onnx import Kokoro
import numpy as np
import soundfile as sf

voice = Kokoro("kokoro-v1.0.int8.onnx", "voices-v1.0.bin")
track = np.zeros(48 * 24000)
for start, end, script in [
    (0, 2.6, "Eight percent downloaded? Tap it."),
    (2.6, 6, "You're watching while the rest downloads."),
    (6, 8.9, "Skip ahead, even past the white bar."),
    (8.9, 12, "It fetches that bit first. Kinky."),
    (12, 15, "Turn on automatic downloads over Wi-Fi."),
    (15, 18, "Open a video. It saves as you watch."),
    (18, 21.7, "Those timestamps in the description? They're chapters now."),
    (21.7, 24, "Even on the offline copy."),
    (24, 27.3, "My safe word is crypto."),
    (27.3, 32, "Preview which titles match, then save to hide them from your feed."),
    (32, 35.5, "Had enough of Count Quackula? Block his channel."),
    (35.5, 38, "He's gone from recommendations, too."),
    (38, 41, "Tap Delete Played. Check the space you'll get back."),
    (41, 45, "Confirm. Finished videos go. The half-watched one stays."),
    (45, 48, "Shades of Jay. Get forked."),
]:
    samples, rate = voice.create(script, voice="bm_george", speed=1.04, lang="en-gb")
    assert rate == 24000
    n = int((end - start - 0.18) * rate)
    print(start, round(len(samples) / rate, 2), round(len(samples) / n, 2), flush=True)
    if len(samples) > n:
        samples, _ = voice.create(
            script, voice="bm_george", speed=1.04 * len(samples) / n, lang="en-gb"
        )
    samples = samples[:n]
    samples[-240:] *= np.linspace(1, 0, 240)
    i = int((start + 0.08) * rate)
    track[i : i + len(samples)] = samples / np.abs(samples).max() * 0.88
sf.write("speech.wav", track, 24000)
