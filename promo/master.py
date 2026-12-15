"""Composite the restored player with the original Android captures.
Run in the prepared edit directory. Output is full-range BGR at 30 fps.
"""

import cv2 as cv, numpy as np, sys, subprocess as sp
from functools import lru_cache
from pathlib import Path
from PIL import Image, ImageFont, ImageDraw

cv.setNumThreads(2)
root = Path(__file__).resolve().parents[1]
blue = "#164adc"
ink = "#0c172d"


def clamp(x):
    return min(1.0, max(0.0, x))


def ease(x):
    x = clamp(x)
    return x * x * x * (10 + x * (-15 + 6 * x))


def sweep(t, a, b):
    return ease((t - a) / (b - a))


def over(dst, src, x, y, opacity=1.0):
    x, y = round(x), round(y)
    h, w = src.shape[:2]
    roi = dst[y : y + h, x : x + w]
    alpha = src[:, :, 3:4].astype("float32") * (opacity / 255)
    roi[:] = roi + (src[:, :, :3].astype("float32") - roi) * alpha


@lru_cache(None)
def letters(s, size, face, colour, limit):
    def font(sz):
        return ImageFont.truetype(
            str(root / "app/src/main/res/font" / ("inter_" + face + ".ttf")), sz
        )

    f = font(size)
    width = f.getlength(s)
    if width > limit:
        f = font(int(size * limit / width))
    a, b, w, h = f.getbbox(s)
    im = Image.new("RGBA", (w - a + 6, h - b + 6))
    ImageDraw.Draw(im).text((3 - a, 3 - b), s, font=f, fill=colour)
    return cv.cvtColor(np.asarray(im), cv.COLOR_RGBA2BGRA)


def text(
    frame,
    string,
    x,
    y,
    size=44,
    face="semibold",
    color=ink,
    width=950,
    alpha=1.0,
    center=False,
):
    label = letters(string, size, face, color, width)
    over(
        frame,
        label,
        x - label.shape[1] / 2 if center else x,
        y - label.shape[0] / 2,
        alpha,
    )


def logo(n):
    return cv.imdecode(
        np.frombuffer(
            sp.check_output(
                ["rsvg-convert", "-w", str(n), str(root / "images/shadesofjay.svg")]
            ),
            np.uint8,
        ),
        -1,
    )


mark = logo(74)
endmark = logo(309)


def canvas():
    y, x = np.mgrid[:1920, :1080].astype(np.float32)
    x = x / 1080
    y = y / 1920
    z = 0.92 * y + 0.22 * x
    streak = (
        0.46 * np.exp(-(((z - 0.93) / 0.13) ** 2))
        + 0.2 * np.exp(-(((z - 0.78) / 0.04) ** 2))
        + 0.27 * np.exp(-(((z - 1.12) / 0.17) ** 2))
    )
    out = np.stack(
        [249 + 6 * y, 247 - 23 * y - 69 * streak, 244 - 40 * y - 134 * streak], 2
    )
    out += np.random.default_rng(2).normal(0, 1.25, (*x.shape, 1))
    return out.clip(0, 255).astype("uint8")


back = canvas()


def roundrect(shape, r):
    h, w = shape
    mask = np.zeros((h, w), np.uint8)
    cv.rectangle(mask, (r, 0), (w - r - 1, h - 1), 255, -1)
    cv.rectangle(mask, (0, r), (w - 1, h - r - 1), 255, -1)
    for x in (r, w - r - 1):
        for y in (r, h - r - 1):
            cv.circle(mask, (x, y), r, 255, -1, cv.LINE_AA)
    return mask


@lru_cache(None)
def surround(h):
    y = 1068 - h // 2
    out = back.copy()
    mask = roundrect((h, 996), 45)
    blur = np.zeros((480, 270), np.uint8)
    blur[(y + 48) // 4 : (y + 48 + h) // 4, 14:256] = 145
    alpha = (
        cv.resize(cv.GaussianBlur(blur, (0, 0), 16), (1080, 1920)).astype("float32")[
            :, :, None
        ]
        / 255
    )
    out[:] = out * (1 - alpha) + np.float32([76, 39, 14]) * alpha
    # Metal rim and a fine highlight along the top edge
    rim = out[y - 6 : y + h + 6, 36:1044]
    cv.copyTo(np.full_like(rim, (100, 93, 89)), roundrect((h + 12, 1008), 51), rim)
    cv.copyTo(
        np.full_like(rim[2:-2, 2:-2], (29, 25, 24)),
        roundrect((h + 8, 1004), 49),
        rim[2:-2, 2:-2],
    )
    return out, mask, y


@lru_cache(None)
def screen(name):
    im = cv.imread(name + ".png")
    if im is None:
        raise RuntimeError(name)
    return im


@lru_cache(None)
def movie(name):
    return np.memmap(name + ".bgr", np.uint8, "r").reshape(-1, 608, 1080, 3)


def play(panel, key, sec):
    rate = {"stars": 25, "night": 25, "perun": 6}.get(key, 30)
    clip = movie(key)
    panel[64:672] = clip[min(len(clip) - 1, int(sec * rate))]
    return panel


def header(out, i, t, d):
    over(out, mark, 67, 78)
    text(out, "ShadesOfJay", 163, 114, 44, "bold")
    text(out, f"0{i}   /   06", 844, 115, 32, "medium", "#4b6289", 164)
    for k in range(6):
        x = 67 + k * 159
        cv.line(out, (x, 1796), (x + 146, 1796), (212, 181, 148), 5, cv.LINE_AA)
        amount = clamp(i - 1 - k + t / d)
        if amount > 0:
            cv.line(
                out,
                (x, 1796),
                (x + int(146 * amount), 1796),
                (216, 73, 24),
                5,
                cv.LINE_AA,
            )


# Timing is in seconds. Headings follow the reveal, not the voice onset.
chapters = [
    (0, "5% downloaded.", "Already playing.", 2.33),
    (5.5, "Seek ahead.", "That part loads first.", 2.65),
    (12, "Watch on Wi-Fi.", "Save automatically.", 0.91),
    (18, "Choose a chapter.", "Jump to 3:30.", 1.92),
    (24.5, "Airplane mode.", "Still playing.", 1.42),
    (30.5, "Clear watched videos.", "Keep the rest.", 3.78),
    (36.5, "", "", 0),
]


def frame(n):
    t = n / 30
    i = max(j for j, a in enumerate(chapters) if a[0] <= t)
    start, head, second, delay = chapters[i]
    u = t - start
    if i == 6:
        out = back.copy()
        z = sweep(u, -0.1, 0.46)
        over(out, endmark, 386, 421 + 65 * (1 - z), z)
        text(
            out, "ShadesOfJay", 540, 899 + 36 * (1 - z), 122, "bold", ink, 920, z, True
        )
        text(
            out,
            "A Grayjay fork for Android",
            540,
            1045,
            49,
            "medium",
            "#354967",
            890,
            sweep(u, 0.12, 0.56),
            True,
        )
        text(
            out,
            "unmb.pw/shadesofjay",
            540,
            1320,
            56,
            "semibold",
            blue,
            900,
            sweep(u, 0.26, 0.72),
            True,
        )
        return out
    duration = chapters[i + 1][0] - start
    h = 1120
    cx = 540
    zoom = 1
    cy = 674
    focus = None
    tap = None
    # The frame coordinates below refer to the 1080x2400 Android screen.
    if t < 2.5:
        panel = screen("becky51")
        cy = 698 - 76 * sweep(t, 0.23, 2.3)
        zoom = 1 + 0.045 * sweep(t, 0.2, 2.3)
        tap = (234, 599, 2.33)
        focus = (681, 680, 685, 96, 0.45, 1.85)
    elif t < 5.5:
        panel = play(screen("becky72").copy(), "night", t - 2.5)

    elif t < 8.5:
        panel = screen("becky88" if t < 8.12 else "becky96")
        cy = 674
        focus = (87, 669, 170, 46, 5.65, 7.45)
        tap = (771, 672, 7.97)
    elif t < 12:
        panel = play(screen("seek7").copy(), "stars", t - 8.5)
        focus = (894, 669, 350, 51, 8.54, 9.75)
    elif t < 15:
        panel = screen("setting4" if t < 13.76 else "setting17")
        panel = cv.convertScaleAbs(panel, alpha=1.89)
        cy = 671
        zoom = 1 + 0.067 * sweep(t, 12, 13.6)
        tap = (922, 699, 13.69)
    elif t < 16.5:
        panel = play(screen("auto3").copy(), "perun", t - 15)
    elif t < 18:
        panel = screen("auto39")
        cy = 788 + 28 * sweep(t, 16.5, 17.65)
        focus = (460, 646, 153, 68, 16.65, 18.1)
    elif t < 20.5:
        panel = play(screen("julia12").copy(), "voice", t - 18)
        cy = 673
        tap = (556, 1140, 20.34)
    elif t < 22:
        panel = play(screen("julia41").copy(), "voice", t - 18)
        cy = 1282
        zoom = 1 + 0.04 * sweep(t, 20.5, 21.7)
        tap = (838, 1320, 21.84)
    elif t < 24.5:
        panel = play(screen("julia41").copy(), "speech", t - 22)
        cy = 772
    elif t < 26:
        panel = screen("offline0")
        cy = 608
        focus = (948, 34, 96, 58, 24.5, 25.6)
        tap = (242, 853, 25.82)
    elif t < 30.5:
        panel = play(screen("offlineplay11").copy(), "nerd", t - 26)
        cy = 608
        focus = (948, 34, 87, 56, 26, 29.7)
    elif t < 32.5:
        panel = screen("delete1")
        cy = 803 - 25 * sweep(t, 30.6, 31.8)
        tap = (910, 469, 32.31)
    elif t < 34.5:
        panel = screen("confirm1")
        cy = 1199
        tap = (858, 1393, 34.32)
    else:
        panel = screen("confirm12")
        cy = 762
    out, mask, y = surround(h)
    out = out.copy()
    header(out, i + 1, u, duration)
    for j, string in enumerate([head, second]):
        enter = sweep(u, 0.0 + delay * j - 0.12, 0.32 + delay * j)
        if i == 0 and not j:
            enter = 1
        if enter:
            text(
                out,
                string,
                62,
                278 + j * 123 + 38 * (1 - enter),
                103,
                "bold",
                blue if j else ink,
                946,
                enter,
            )
    # Keep the recorded geometry intact during the camera moves.
    scale = 996 * zoom / 1080
    mat = np.float32([[scale, 0, 498 - cx * scale], [0, scale, h / 2 - cy * scale]])
    crop = cv.warpAffine(panel, mat, (996, h), flags=cv.INTER_LINEAR)
    if tap:
        x, b, at = tap
        v = t - at
        if -0.32 < v < 0.48:
            p = (int(498 + (x - cx) * scale), int(h / 2 + (b - cy) * scale))
            tmp = crop.copy()
            rad = round(48 - 21 * sweep(v, -0.32, 0) + 56 * sweep(v, 0, 0.44))
            cv.circle(tmp, p, rad, (255, 254, 246), 6, cv.LINE_AA)
            cv.circle(tmp, p, rad - 7, (254, 145, 42), 5, cv.LINE_AA)
            cv.circle(tmp, p, 10, (255, 255, 255), -1, cv.LINE_AA)
            alpha = sweep(v, -0.32, -0.15) * (1 - sweep(v, 0, 0.42))
            crop = cv.addWeighted(tmp, alpha, crop, 1 - alpha, 0)
    if focus:
        x, b, w, ht, a, z = focus
        alpha = sweep(t, a, a + 0.2) * (1 - sweep(t, z - 0.18, z))
        if alpha:
            xx = int(498 + (x - cx - w / 2) * scale)
            yy = int(h / 2 + (b - cy - ht / 2) * scale)
            tmp = crop.copy()
            ww = int(w * scale)
            hh = int(ht * scale)
            m = roundrect((hh, ww), min(hh // 2 - 1, 19))
            borders = cv.findContours(m, cv.RETR_EXTERNAL, cv.CHAIN_APPROX_SIMPLE)[0]
            cv.drawContours(
                tmp, borders, -1, (255, 184, 81), 4, cv.LINE_AA, offset=(xx, yy)
            )
            crop = cv.addWeighted(tmp, alpha, crop, 1 - alpha, 0)
    cv.copyTo(crop, mask, out[y : y + h, 42:1038])
    # Contextual data readouts are placed outside the captured screen.
    for a, b, label in [
        (0, 2.4, "Downloads"),
        (2.5, 5.5, "Dr. Becky   /   Night Sky News"),
        (5.5, 7.85, "White sections are saved on this device"),
        (8.1, 12, "Jump to 18:39"),
        (12, 15, "Settings   /   Downloads"),
        (15, 18, "Perun   /   Automatic download"),
        (18, 24.5, "Julia Turc   /   Realtime voice models"),
        (24.5, 30.5, "Nerd Snipe   /   Astra 6.3 Blew Us Away"),
        (30.5, 34.5, "Downloads   /   Delete played"),
        (34.5, 36.5, "183.93 MB freed"),
    ]:
        if a <= t < b:
            visible = sweep(t, a, a + 0.2) * (1 - sweep(t, b - 0.16, b))
            text(
                out,
                label,
                540,
                1711 + 12 * (1 - visible),
                39,
                "medium",
                "#122448",
                915,
                visible,
                True,
            )
    return out


if len(sys.argv) > 1:
    pics = [
        cv.resize(frame(round(t * 30)), (216, 384), interpolation=3)
        for t in [
            1.3,
            3.9,
            7.95,
            10,
            13.65,
            15.4,
            17.4,
            20.27,
            21.8,
            22.8,
            25.4,
            27.6,
            32.23,
            33.6,
            35.4,
            38,
        ]
    ]
    cv.imwrite(
        "proof.jpg",
        np.vstack([np.hstack(pics[a : a + 4]) for a in range(0, 16, 4)]),
        [cv.IMWRITE_JPEG_QUALITY, 96],
    )
else:
    for n in range(1200):
        sys.stdout.buffer.write(frame(n).tobytes())
