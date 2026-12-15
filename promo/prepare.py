"""Extract Android control states and matched playback ranges for the master edit."""

from pathlib import Path
import subprocess as sp
import cv2
import av
import os

captures = Path(
    os.environ.get("JAY_CAPTURES", Path.home() / "Downloads/ShadesOfJay-Captures")
)
states = dict(
    becky=[51, 72, 88, 96],
    seek=[7],
    setting=[4, 17],
    auto=[3, 39],
    julia=[12, 41],
    offline=[0],
    offlineplay=[11],
    delete=[1],
    confirm=[1, 12],
)
for name, indices in states.items():
    with av.open(str(captures / (name + ".mp4"))) as container:
        for i, frame in enumerate(container.decode(video=0)):
            if i in indices:
                if not cv2.imwrite(f"{name}{i}.png", frame.to_ndarray(format="bgr24")):
                    raise OSError("Could not extract " + name)
            if i == indices[-1]:
                break
# Nominal source rate is retained. The editor samples these ranges by elapsed time.
for key, video, start, end, offset, duration, rate in [
    ("night", "afylS3kSqco", "00:00:00", "00:00:14", 0, 4, 25),
    ("stars", "afylS3kSqco", "00:18:32", "00:18:57", 7.3, 4, 25),
    ("voice", "hyhANozV9Nw", "00:00:00", "00:00:28", 18.2, 5, 30),
    ("speech", "hyhANozV9Nw", "00:03:26", "00:03:42", 4.3, 3, 30),
    ("perun", "eABgskE9Mg0", "00:00:00", "00:00:48", 2, 2, 6),
    ("nerd", "FKKO0O7DjZA", "00:00:00", "00:00:44", 36, 5, 30),
]:
    sp.run(
        [
            "uv",
            "run",
            "--with",
            "yt-dlp[default]",
            "yt-dlp",
            "--ignore-config",
            "--js-runtimes",
            "node",
            "--no-playlist",
            "-f",
            "bv[height<=1080][ext=mp4][vcodec^=avc]/bv[height<=1080][ext=mp4]/b[height<=720]",
            "--download-sections",
            f"*{start}-{end}",
            "--no-progress",
            "-o",
            key + ".mp4",
            "https://www.youtube.com/watch?v=" + video,
        ],
        check=True,
    )
    sp.run(
        [
            "ffmpeg",
            "-v",
            "error",
            "-y",
            "-threads",
            "3",
            "-ss",
            str(offset),
            "-i",
            key + ".mp4",
            "-t",
            str(duration),
            "-vf",
            f"fps={rate},scale=1080:608:flags=lanczos",
            "-threads",
            "3",
            "-pix_fmt",
            "bgr24",
            "-f",
            "rawvideo",
            key + ".bgr",
        ],
        check=True,
    )
