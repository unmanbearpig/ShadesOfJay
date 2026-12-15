#!/usr/bin/env python3
"""Composes the ShadesOfJay feature video from the screen recordings in footage/.

    python3 render.py                 writes out/shadesofjay.mp4 (with out/music.wav if it exists)
    python3 render.py --stills 5 16   writes out/still_<t>.png for the given seconds

Black canvas, white type, hairlines. The phone screen sits on the right, the caption on the
left. Under the caption a strip repeats the player's seek bar, enlarged, from the same pixels.
"""
import json
import os
import subprocess
import sys

import numpy as np
from PIL import Image, ImageDraw, ImageFont

HERE = os.path.dirname(os.path.abspath(__file__))
FOOTAGE = os.path.join(HERE, "footage")
OUT = os.path.join(HERE, "out")
FONTS = os.path.join(HERE, "..", "..", "app", "src", "main", "res", "font")

W, H, FPS = 1920, 1080, 30
SRC_W, SRC_H = 1080, 2400
# The phone window: 640x960 on the canvas shows 1080x1620 of the recording
PH_X, PH_Y, PH_W, PH_H = 1180, 60, 640, 960
K = PH_W / SRC_W
SCALED_H = round(SRC_H * K)
COL_X = 120
COL_W = 920
TOP = 270

WHITE = (255, 255, 255)
SECONDARY = (214, 214, 214)
MUTED = (163, 163, 163)
HAIR = 0.22


def font(name, size):
    return ImageFont.truetype(os.path.join(FONTS, name), size)


def mono(size):
    path = subprocess.run(["fc-match", "-f", "%{file}", "DejaVu Sans Mono"], capture_output=True, text=True).stdout
    return ImageFont.truetype(path, size)


F_TITLE = font("inter_semibold.ttf", 78)
F_HERO = font("inter_semibold.ttf", 132)
F_BODY = font("inter_regular.ttf", 35)
F_LIST = font("inter_regular.ttf", 44)
F_WORD = font("inter_semibold.ttf", 26)
F_LINK = None
F_MONO = None
F_MONO_S = None


def ease(x):
    x = min(1.0, max(0.0, x))
    return 1 - (1 - x) ** 3


def ease_io(x):
    x = min(1.0, max(0.0, x))
    return 3 * x * x - 2 * x * x * x


class Layer:
    """A pre-rendered RGBA picture placed on the canvas with an opacity."""

    def __init__(self, image, x, y):
        a = np.asarray(image.convert("RGBA"), dtype=np.float32)
        self.rgb = a[:, :, :3]
        self.alpha = a[:, :, 3:4] / 255.0
        self.x, self.y = x, y
        self.h, self.w = a.shape[:2]

    def draw(self, canvas, opacity=1.0, dx=0, dy=0):
        if opacity <= 0.003:
            return
        x, y = int(round(self.x + dx)), int(round(self.y + dy))
        x0, y0 = max(0, x), max(0, y)
        x1, y1 = min(W, x + self.w), min(H, y + self.h)
        if x1 <= x0 or y1 <= y0:
            return
        a = self.alpha[y0 - y:y1 - y, x0 - x:x1 - x] * opacity
        region = canvas[y0:y1, x0:x1]
        region[:] = region * (1 - a) + self.rgb[y0 - y:y1 - y, x0 - x:x1 - x] * a


def text_layer(lines, x, y, spacing=None):
    """lines: (text, font, colour) tuples, stacked. Returns a Layer and its height."""
    pad = 8
    widths, heights = [], []
    for text, f, _ in lines:
        box = f.getbbox(text or " ")
        widths.append(box[2])
        ascent, descent = f.getmetrics()
        heights.append(ascent + descent)
    gaps = spacing or [0] * len(lines)
    total = sum(heights) + sum(gaps)
    img = Image.new("RGBA", (max(widths) + pad * 2, total + pad * 2), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    cy = pad
    for (text, f, colour), h, gap in zip(lines, heights, gaps):
        cy += gap
        d.text((pad, cy), text, font=f, fill=colour + (255,))
        cy += h
    return Layer(img, x - pad, y - pad), total


def wrap(text, f, width):
    words, lines, line = text.split(), [], ""
    for word in words:
        trial = (line + " " + word).strip()
        if f.getlength(trial) <= width or not line:
            line = trial
        else:
            lines.append(line)
            line = word
    if line:
        lines.append(line)
    return lines


def box_layer(x, y, w, h, label=None, opacity=1.0):
    """A hairline rectangle with an optional label above it."""
    pad = 40
    img = Image.new("RGBA", (w + pad * 2, h + pad * 2), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    d.rectangle([pad, pad, pad + w - 1, pad + h - 1], outline=(255, 255, 255, int(255 * opacity)), width=2)
    if label:
        d.text((pad, pad - 28), label, font=F_MONO_S, fill=(255, 255, 255, 255))
    return Layer(img, x - pad, y - pad)


def ring_layers():
    """Tap ripples at a few sizes: a ring that grows and fades."""
    layers = []
    for i in range(16):
        p = i / 15
        size = 140
        scale = 3
        img = Image.new("RGBA", (size * scale, size * scale), (0, 0, 0, 0))
        d = ImageDraw.Draw(img)
        r = (16 + 34 * ease(p)) * scale
        c = size * scale / 2
        alpha = int(255 * (1 - p) ** 1.5)
        d.ellipse([c - r, c - r, c + r, c + r], outline=(255, 255, 255, alpha), width=3 * scale)
        if p < 0.4:
            r2 = 15 * scale
            d.ellipse([c - r2, c - r2, c + r2, c + r2], fill=(255, 255, 255, int(120 * (1 - p / 0.4))))
        layers.append(Layer(img.resize((size, size), Image.LANCZOS), -size // 2, -size // 2))
    return layers


class Clip:
    """Frames of one or more stretches of a recording, at 30 fps: (file, start, end, speed)."""

    def __init__(self, segments, bar_y=None):
        self.segments = segments
        self.bar_y = bar_y
        self.frames = self._read(f"scale={PH_W}:{SCALED_H}:flags=lanczos", PH_W * SCALED_H * 3, (SCALED_H, PH_W, 3))
        self.bars = self._read(f"crop={SRC_W}:4:0:{bar_y - 1}", SRC_W * 4 * 3, (4, SRC_W, 3)) if bar_y else None
        self.last = None
        self.last_bar = None
        self.count = 0

    def _read(self, vf, size, shape):
        for name, start, end, speed in self.segments:
            cmd = ["ffmpeg", "-v", "error", "-ss", str(start), "-t", str(end - start),
                   "-i", os.path.join(FOOTAGE, name),
                   "-vf", f"setpts=(PTS-STARTPTS)/{speed},fps={FPS},{vf}",
                   "-f", "rawvideo", "-pix_fmt", "rgb24", "-"]
            proc = subprocess.Popen(cmd, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL)
            limit = int(round((end - start) / speed * FPS))
            n = 0
            while n < limit:
                raw = proc.stdout.read(size)
                if len(raw) < size:
                    break
                yield np.frombuffer(raw, np.uint8).reshape(shape)
                n += 1
            proc.stdout.close()
            proc.terminate()
            proc.wait()
            # A recording has no new frame while the screen stands still: hold the last one
            while n < limit:
                yield None
                n += 1

    def next(self):
        frame = next(self.frames, None)
        if frame is not None:
            self.last = frame
        if self.bars is not None:
            bar = next(self.bars, None)
            if bar is not None:
                self.last_bar = bar
        self.count += 1
        return self.last, self.last_bar

    def source_time_to_local(self, name, t):
        """Seconds into the clip at which the recording's time t shows, or None."""
        at = 0.0
        for seg_name, start, end, speed in self.segments:
            if seg_name == name and start <= t < end:
                return at + (t - start) / speed
            at += (end - start) / speed
        return None


def taps_of(name):
    path = os.path.join(FOOTAGE, name.replace(".mp4", ".taps.json"))
    if not os.path.exists(path):
        return []
    return [(e["tMs"] / 1000.0, e["x"], e["y"]) for e in json.load(open(path))["events"] if e["kind"] == "tap"]


# ---------------------------------------------------------------------------------------------
# The film. Times in seconds.
# pan: list of (local second, source y of the window top), eased between the points
SCENES = [
    dict(kind="title", start=0.0, end=3.6),
    dict(kind="feature", start=3.6, end=13.6, n=1,
         title=["Plays while", "it downloads"],
         body="Open a video on Wi-Fi. The app downloads it and plays from the download.",
         segments=[("s1_astra.mp4", 17.0, 47.0, 3.0)], bar_y=747, speed_tag="3× speed", pan=[(0, 0)]),
    dict(kind="feature", start=13.6, end=22.6, n=2,
         title=["Seek anywhere"],
         body="Jump ahead of the download. It moves to that spot and playback goes on.",
         segments=[("s2_becky.mp4", 9.0, 14.0, 1.0), ("s2_becky.mp4", 14.0, 26.0, 3.0)], bar_y=747, pan=[(0, 0)],
         speed_tag_from=5.0, speed_tag="3× speed"),
    dict(kind="feature", start=22.6, end=29.6, n=3,
         title=["Then it plays", "offline"],
         body="When the download ends, the player keeps reading the same file. Playback goes on without a gap.",
         segments=[("s1_astra.mp4", 45.5, 52.5, 1.0)], bar_y=747, pan=[(0, 0)],
         boxes=[dict(src=(905, 38, 130, 62), label="AIRPLANE MODE", label_side="left", from_local=1.9)]),
    dict(kind="feature", start=29.6, end=39.2, n=4,
         title=["Chapters from", "the description"],
         body="A list of time stamps becomes chapters, for downloaded videos too.",
         segments=[("s4_chapters.mp4", 10.9, 14.5, 1.0), ("s4_chapters.mp4", 19.4, 25.4, 1.0)],
         pan=[(0, 0), (0.5, 0), (1.7, 780), (3.6, 780), (3.6001, 140)],
         boxes=[dict(src=(24, 1712, 780, 512), label="TIME STAMPS", label_side="right", from_local=2.0, to_local=3.5)]),
    dict(kind="feature", start=39.2, end=46.4, n=5,
         title=["Delete played"],
         body="One tap removes every download you watched to the end.",
         segments=[("s5_delete.mp4", 0.6, 9.2, 1.2)], pan=[(0, 130)]),
    dict(kind="list", start=46.4, end=52.6,
         title="Also in the fork",
         items=["Downloads resume after an error",
                "Feed filters, per channel and global",
                "Hide watched videos",
                "Block creators",
                "Import files fetched with yt-dlp"]),
    dict(kind="end", start=52.6, end=58.6),
]
DURATION = SCENES[-1]["end"]
FEATURES = [s for s in SCENES if s["kind"] == "feature"]


def stored_fraction(bar):
    """The share of the seek bar that is on the device: white ahead, bright blue behind."""
    row = bar[1:3].astype(np.int32).mean(axis=0)
    r, g, b = row[:, 0], row[:, 1], row[:, 2]
    white = (r > 200) & (g > 200) & (b > 200)
    blue = (b > 180) & (r < 110)
    return float((white | blue).mean())


def main():
    global F_MONO, F_MONO_S, F_LINK
    F_MONO = mono(22)
    F_MONO_S = mono(18)
    F_LINK = mono(34)
    os.makedirs(OUT, exist_ok=True)

    stills = None
    if "--stills" in sys.argv:
        stills = sorted(float(v) for v in sys.argv[sys.argv.index("--stills") + 1:])

    rings = ring_layers()
    logo_png = os.path.join(OUT, "logo.png")
    subprocess.run(["magick", "-background", "none", "-density", "300",
                    os.path.join(HERE, "..", "..", "images", "shadesofjay.svg"), "-resize", "440x440", logo_png], check=True)
    logo = Layer(Image.open(logo_png), 1280, 300)
    wordmark, _ = text_layer([("ShadesOfJay", F_WORD, WHITE)], COL_X, 64)
    hair_top = Layer(Image.new("RGBA", (COL_W, 1), (255, 255, 255, int(255 * HAIR))), COL_X, 118)
    phone_frame = box_layer(PH_X - 1, PH_Y - 1, PH_W + 2, PH_H + 2, opacity=0.45)
    tick_on = Layer(Image.new("RGBA", (64, 3), (255, 255, 255, 255)), 0, 0)
    tick_off = Layer(Image.new("RGBA", (64, 3), (255, 255, 255, int(255 * HAIR))), 0, 0)

    # Pre-render the text of every scene
    for s in SCENES:
        if s["kind"] == "feature":
            s["kicker"], _ = text_layer([(f"{s['n']:02d} / {len(FEATURES):02d}", F_MONO, MUTED)], COL_X, TOP)
            lines = [(t, F_TITLE, WHITE) for t in s["title"]]
            s["title_layer"], th = text_layer(lines, COL_X - 4, TOP + 48, spacing=[0] + [-6] * (len(lines) - 1))
            body = wrap(s["body"], F_BODY, 800)
            s["body_layer"], bh = text_layer([(t, F_BODY, SECONDARY) for t in body], COL_X, TOP + 48 + th + 34,
                                             spacing=[0] + [8] * (len(body) - 1))
            s["bar_top"] = TOP + 48 + th + 34 + bh + 78
            if s.get("bar_y"):
                s["bar_label"], _ = text_layer([("SEEK BAR", F_MONO_S, MUTED)], COL_X, s["bar_top"] - 34)
                legend = Image.new("RGBA", (COL_W, 30), (0, 0, 0, 0))
                d = ImageDraw.Draw(legend)
                x = 0
                for colours, label in ((((255, 255, 255),), "downloaded"), (((41, 97, 233),), "played"),
                                       (((126, 126, 126), (12, 30, 72)), "not here yet")):
                    for colour in colours:
                        d.rectangle([x, 9, x + 13, 22], fill=colour + (255,))
                        x += 18
                    d.text((x + 6, 3), label, font=F_MONO_S, fill=MUTED + (255,))
                    x += 6 + int(F_MONO_S.getlength(label)) + 40
                s["legend"] = Layer(legend, COL_X, s["bar_top"] + 36)
            if s.get("speed_tag"):
                s["speed_layer"], _ = text_layer([(s["speed_tag"], F_MONO_S, MUTED)], PH_X, PH_Y + PH_H + 14)
            for b in s.get("boxes", []):
                b["layer_cache"] = {}
        elif s["kind"] == "title":
            s["hero"], hh = text_layer([("ShadesOfJay", F_HERO, WHITE)], COL_X - 8, 360)
            s["sub"], _ = text_layer([("A Grayjay fork. Videos play while they download.", F_LIST, SECONDARY)], COL_X, 360 + hh + 30)
        elif s["kind"] == "list":
            s["title_layer"], th = text_layer([(s["title"], F_TITLE, WHITE)], COL_X - 4, 200)
            s["item_layers"] = []
            y = 200 + th + 56
            for item in s["items"]:
                layer, ih = text_layer([(item, F_LIST, SECONDARY)], COL_X + 46, y)
                mark, _ = text_layer([("→", F_LIST, MUTED)], COL_X, y)
                s["item_layers"].append((layer, mark))
                y += ih + 26
        elif s["kind"] == "end":
            s["hero"], hh = text_layer([("ShadesOfJay", F_HERO, WHITE)], COL_X - 8, 250)
            s["links"], lh = text_layer([("unmb.pw/shadesofjay", F_LINK, WHITE),
                                         ("github.com/unmanbearpig/ShadesOfJay", F_LINK, SECONDARY)],
                                        COL_X, 250 + hh + 50, spacing=[0, 18])
            fine = ["Unofficial fork of Grayjay by FUTO. Not affiliated with FUTO.",
                    "On screen: videos by Nerd Snipe, Dr. Becky, Perun and Julia Turc on YouTube.",
                    "They belong to their creators."]
            s["fine"], _ = text_layer([(t, F_MONO_S, MUTED) for t in fine], COL_X, 860, spacing=[0, 10, 10])

    encoder = None
    if stills is None:
        target = os.path.join(OUT, "shadesofjay.mp4")
        cmd = ["ffmpeg", "-v", "error", "-y", "-f", "rawvideo", "-pix_fmt", "rgb24", "-s", f"{W}x{H}",
               "-r", str(FPS), "-i", "-"]
        music = os.path.join(OUT, "music.wav")
        if os.path.exists(music):
            cmd += ["-i", music, "-c:a", "aac", "-b:a", "160k", "-shortest"]
        cmd += ["-c:v", "libx264", "-preset", "slow", "-crf", "17", "-pix_fmt", "yuv420p",
                "-movflags", "+faststart", target]
        encoder = subprocess.Popen(cmd, stdin=subprocess.PIPE)

    clips = {}
    total = int(round(DURATION * FPS))
    prev_phone = None
    for i in range(total):
        t = i / FPS
        scene = next(s for s in SCENES if s["start"] <= t < s["end"])
        local = t - scene["start"]
        left = scene["end"] - t
        fade = ease(local / 0.4) * ease(left / 0.25)
        rise = (1 - ease(local / 0.5)) * 18
        wanted = stills is None or any(abs(t - st) < 0.5 / FPS for st in stills)

        frame = bar = None
        if scene["kind"] == "feature":
            clip = clips.get(scene["n"])
            if clip is None:
                clip = clips[scene["n"]] = Clip(scene["segments"], scene.get("bar_y"))
            frame, bar = clip.next()
        if not wanted:
            continue

        canvas = np.zeros((H, W, 3), dtype=np.float32)

        if scene["kind"] == "feature":
            # The pan: where the top of the window sits on the recording
            pan = scene["pan"]
            top = pan[-1][1]
            for (t0, y0), (t1, y1) in zip(pan, pan[1:]):
                if t0 <= local < t1:
                    top = y0 + (y1 - y0) * ease_io((local - t0) / (t1 - t0))
                    break
            if local < pan[0][0]:
                top = pan[0][1]
            sy = int(round(top * K))
            sy = max(0, min(SCALED_H - PH_H, sy))
            if frame is not None:
                phone_fade = ease(local / 0.3) * ease(left / 0.2)
                canvas[PH_Y:PH_Y + PH_H, PH_X:PH_X + PH_W] = frame[sy:sy + PH_H].astype(np.float32) * phone_fade
            phone_frame.draw(canvas)

            wordmark.draw(canvas)
            hair_top.draw(canvas)
            scene["kicker"].draw(canvas, fade)
            scene["title_layer"].draw(canvas, fade, dy=rise)
            scene["body_layer"].draw(canvas, ease((local - 0.15) / 0.45) * ease(left / 0.25), dy=rise)

            if bar is not None:
                reveal = ease((local - 0.5) / 0.5) * ease(left / 0.25)
                scene["bar_label"].draw(canvas, reveal)
                row = Image.fromarray(bar[1:3].mean(axis=0).astype(np.uint8)[None, :, :]).resize((COL_W, 1), Image.BILINEAR)
                strip = np.repeat(np.asarray(row, dtype=np.float32), 18, axis=0)
                y = scene["bar_top"]
                canvas[y:y + 18, COL_X:COL_X + COL_W] = strip * reveal
                scene["legend"].draw(canvas, reveal)
                percent = f"ON DEVICE {round(stored_fraction(bar) * 100):3d}%"
                readout, _ = text_layer([(percent, F_MONO_S, WHITE)], COL_X + COL_W - int(F_MONO_S.getlength(percent)), y - 34)
                readout.draw(canvas, reveal)

            if scene.get("speed_tag"):
                since = local - scene.get("speed_tag_from", 0)
                scene["speed_layer"].draw(canvas, ease(since / 0.2) * ease(left / 0.2) if since >= 0 else 0)

            for b in scene.get("boxes", []):
                since = local - b["from_local"]
                until = b.get("to_local", 1e9) - local
                if since < 0 or until < 0:
                    continue
                x, y0, w, h = b["src"]
                bx = PH_X + x * K
                by = PH_Y + y0 * K - sy
                layer = box_layer(int(bx), int(by), int(w * K), int(h * K))
                op = ease(since / 0.25) * ease(until / 0.2)
                layer.draw(canvas, op)
                label, _ = text_layer([(b["label"], F_MONO_S, WHITE)], 0, 0)
                if b.get("label_side") == "left":
                    label.x, label.y = int(bx) - label.w - 6, int(by) + int(h * K) // 2 - label.h // 2
                elif b.get("label_side") == "right":
                    label.x, label.y = int(bx + w * K) + 10, int(by) + int(h * K) // 2 - label.h // 2
                else:
                    label.x, label.y = int(bx) - 8, int(by) - label.h - 2
                backing = Layer(Image.new("RGBA", (label.w, label.h), (0, 0, 0, 255)), label.x, label.y)
                backing.draw(canvas, op * 0.85)
                label.draw(canvas, op)

            # Taps
            for name in {seg[0] for seg in scene["segments"]}:
                for tap_t, tx, ty in taps_of(name):
                    at = clips[scene["n"]].source_time_to_local(name, tap_t)
                    if at is None:
                        continue
                    age = local - at
                    if 0 <= age < 0.5:
                        px = PH_X + tx * K
                        py = PH_Y + ty * K - sy
                        if PH_Y <= py <= PH_Y + PH_H:
                            rings[min(15, int(age / 0.5 * 16))].draw(canvas, 1.0, dx=px, dy=py)

            # Which feature this is
            for n in range(len(FEATURES)):
                tick = tick_on if n + 1 == scene["n"] else tick_off
                tick.draw(canvas, 1.0, dx=COL_X + n * 76, dy=1012)

        elif scene["kind"] == "title":
            scene["hero"].draw(canvas, ease(local / 0.6) * ease(left / 0.3), dy=rise)
            logo.draw(canvas, ease((local - 0.2) / 0.7) * ease(left / 0.3))
            scene["sub"].draw(canvas, ease((local - 0.5) / 0.6) * ease(left / 0.3), dy=(1 - ease((local - 0.5) / 0.6)) * 14)

        elif scene["kind"] == "list":
            wordmark.draw(canvas)
            hair_top.draw(canvas)
            scene["title_layer"].draw(canvas, fade, dy=rise)
            for n, (layer, mark) in enumerate(scene["item_layers"]):
                since = local - (0.45 + n * 0.32)
                op = ease(since / 0.35) * ease(left / 0.25)
                mark.draw(canvas, op)
                layer.draw(canvas, op, dx=(1 - ease(since / 0.4)) * 14)

        elif scene["kind"] == "end":
            scene["hero"].draw(canvas, ease(local / 0.6), dy=rise)
            logo.draw(canvas, ease((local - 0.2) / 0.7))
            scene["links"].draw(canvas, ease((local - 0.5) / 0.6))
            scene["fine"].draw(canvas, ease((local - 1.1) / 0.6))
            # Fade the film out
            canvas *= ease((DURATION - t) / 0.8)

        out = np.clip(canvas, 0, 255).astype(np.uint8)
        if stills is not None:
            Image.fromarray(out).save(os.path.join(OUT, f"still_{t:05.1f}.png"))
        else:
            encoder.stdin.write(out.tobytes())
            if i % 150 == 0:
                print(f"{t:5.1f}s / {DURATION:.1f}s", flush=True)

    if encoder:
        encoder.stdin.close()
        encoder.wait()
        print("wrote", os.path.join(OUT, "shadesofjay.mp4"))


if __name__ == "__main__":
    main()
