"""Edit 1080x2400 Android recordings. Shot ranges use decoded frame numbers."""

from pathlib import Path
import subprocess as sp, sys, io
from PIL import Image, ImageDraw, ImageFont
import numpy as np
from scipy.io import wavfile
from scipy.signal import resample_poly, butter, sosfilt

source = Path(sys.argv[1])
work = Path(sys.argv[2])
# source, first and last frames, duration, vertical crop, chapter, subtitle
cuts = [
    ("intro", 0, 27, 2.5, 0, 0, "Video playback on Android"),
    ("perun", 12, 54, 2.5, 64, 1, "Select Download in the player."),
    ("perun", 61, 63, 1.5, 822, 1, "Choose a resolution."),
    ("becky", 36, 56, 2.5, 0, 1, "Open the video under Downloading."),
    ("becky", 66, 79, 2, 0, 1, "Playback starts as the download continues."),
    ("becky", 80, 91, 2.5, 0, 2, "White sections are already on the device."),
    ("becky", 92, 96, 1, 0, 2, "Seek beyond the downloaded section."),
    ("seek", 1, 42, 4, 0, 2, "The player fetches the selected section first."),
    ("setting", 1, 20, 3, 0, 3, "Enable Download videos you watch."),
    ("auto", 0, 24, 1.5, 0, 3, "Open a video on Wi-Fi."),
    ("auto", 31, 43, 2.5, 0, 3, "The download is marked Auto."),
    ("julia", 0, 41, 3, 0, 4, "Open Chapters in the player."),
    ("chapter", 4, 36, 3, 667, 4, "Select Speech-to-Text to jump to 3:30."),
    ("chapter", 37, 47, 1.5, 0, 4, "Playback resumes at the selected chapter."),
    ("offline", 0, 3, 2, 0, 5, "Open a saved video in airplane mode."),
    ("offline", 11, 42, 2.5, 0, 5, "Playback uses the file on the device."),
    ("offlineplay", 0, 19, 2, 0, 5, "Playback uses the file on the device."),
    ("delete", 0, 4, 2, 182, 6, "Select Delete played in Downloads."),
    ("confirm", 0, 2, 1.5, 392, 6, "Review the size before confirming."),
    ("confirm", 7, 17, 2.5, 182, 6, "The two unfinished videos remain."),
    (None, 0, 0, 3, 0, 7, "unmb.pw/shadesofjay"),
]
titles = [
    "ShadesOfJay",
    "Play during download",
    "Seek ahead",
    "Automatic downloads",
    "Chapters from timestamps",
    "Offline playback",
    "Remove watched videos",
    "ShadesOfJay",
]
starts = np.cumsum([0] + [cut[3] for cut in cuts])
length = starts[-1]
fps = 30


def sound():
    hz, music = wavfile.read(work / "music.wav")
    music = (
        np.pad(music.astype(float), ((0, round(length * hz) - len(music)), (0, 0)))
        * 0.27
    )
    for pos, i in [
        (0, 0),
        (2.58, 1),
        (6.7, 2),
        (10.63, 3),
        (13.66, 4),
        (18.2, 8),
        (21.65, 9),
        (25.53, 5),
        (32.65, 6),
        (39.15, 10),
        (42.23, 11),
        (45.13, 7),
    ]:
        r, v = wavfile.read(work / f"v{i}.wav")
        v = resample_poly(v.astype(float), hz, r)
        v = sosfilt(butter(2, [110, 8100], fs=hz, btype="band", output="sos"), v)
        v *= 1 + 0.13 * np.sin(2 * np.pi * 67 * np.arange(len(v)) / hz)
        v = 15000 * np.tanh(v / (np.std(v) * 3.6))
        a = round(pos * hz)
        b = min(a + len(v), len(music))
        music[a:b] += v[: b - a, None]
    music[-24000:] *= np.linspace(1, 0, 24000)[:, None]
    wavfile.write(work / "mixed.wav", hz, np.int16(music))


def label(im, x, y, text, size, width, regular=False, col="#f3f7ff"):
    d = ImageDraw.Draw(im)
    path = "app/src/main/res/font/inter_" + ("regular" if regular else "bold") + ".ttf"
    font = ImageFont.truetype(path, size)
    if font.getlength(text) > width:
        font = ImageFont.truetype(path, int(size * width / font.getlength(text)))
    d.text((x, y), text, font=font, fill=col, anchor="lm")


def base(i, sub):
    im = Image.new("RGB", (1080, 1920), "#0a101b")
    if i == 7:
        logo = Image.open(
            io.BytesIO(
                sp.check_output(["rsvg-convert", "-w", "336", "images/shadesofjay.svg"])
            )
        ).convert("RGBA")
        im.paste(logo, (372, 471), logo)
        label(im, 213, 957, "ShadesOfJay", 102, 670)
        label(im, 236, 1085, "A Grayjay fork for Android", 49, 626, True)
        label(im, 263, 1360, sub, 51, 555, False, "#9ac7ff")
        return im
    label(im, 60, 78, "ShadesOfJay" if i else "ANDROID", 39, 410, False, "#94c2ff")
    label(im, 838, 78, f"0{i}   /   06" if i else "OVERVIEW", 32, 179, True, "#c6d8ee")
    label(im, 57, 184, titles[i], 72, 960)
    label(im, 58, 1572, sub, 48, 966, True)
    ImageDraw.Draw(im).rectangle((58, 1682, 1021, 1687), fill="#2b384a")
    return im


def render():
    for step, (file, lo, hi, sec, y, i, sub) in enumerate(cuts):
        plate = base(i, sub)
        count = round(sec * fps)
        if file:
            command = [
                "ffmpeg",
                "-v",
                "error",
                "-threads",
                "2",
                "-i",
                str(source / (file + ".mp4")),
                "-vf",
                f"trim=start_frame={lo}:end_frame={hi + 1},crop=1080:1220:0:{y},settb=1/30,setpts=N",
                "-fps_mode",
                "passthrough",
                "-enc_time_base",
                "1:30",
                "-pix_fmt",
                "rgb24",
                "-f",
                "rawvideo",
                "-",
            ]
            proc = sp.Popen(command, stdout=sp.PIPE)
        current = -1
        for k in range(count):
            target = round((hi - lo) * k / (count - 1))
            if file:
                while current < target:
                    data = proc.stdout.read(1080 * 1220 * 3)
                    plate.paste(Image.frombytes("RGB", (1080, 1220), data), (0, 264))
                    current += 1
                d = ImageDraw.Draw(plate)
                d.rectangle(
                    (58, 1682, 58 + int(963 * (starts[step] + k / fps) / length), 1687),
                    fill="#78afff",
                )
            # Editorial highlights follow controls in the original Android footage.
            out = plate
            for at, x, cy, w, h in [
                (3.65, 850, 1140, 138, 148),
                (7.95, 534, 602, 1000, 266),
                (13.84, 772, 666, 92, 44),
                (19.6, 922, 697, 134, 90),
                (24.24, 451, 642, 132, 52),
                (26.55, 558, 1139, 136, 134),
                (30.7, 540, 1323, 993, 150),
                (34.1, 207, 845, 330, 250),
                (40.27, 898, 468, 278, 102),
                (42.35, 852, 1395, 285, 127),
            ]:
                dt = abs(starts[step] + k / fps - at)
                if dt < 0.52 and 0 < cy - y < 1220:
                    out = plate.copy()
                    pad = round(14 * dt)
                    mid = cy - y + 264
                    ImageDraw.Draw(out).rounded_rectangle(
                        (
                            x - w // 2 - pad,
                            mid - h // 2 - pad,
                            x + w // 2 + pad,
                            mid + h // 2 + pad,
                        ),
                        radius=24,
                        outline="#83ccff",
                        width=5,
                    )
            sys.stdout.buffer.write(out.tobytes())
        if file:
            proc.stdout.close()
            assert proc.wait() == 0


if __name__ == "__main__":
    if "sound" in sys.argv:
        sound()
    else:
        render()
