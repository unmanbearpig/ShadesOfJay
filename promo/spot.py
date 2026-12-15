"""Run from repo root with Anton-Regular.ttf in the working directory.
Requires pycairo, NumPy, SciPy, DejaVu Sans, librsvg and FFmpeg."""

import os
import cairo, ctypes, io, subprocess as sp, sys
from math import *

fc = ctypes.CDLL("libfontconfig.so.1")
assert fc.FcConfigAppFontAddFile(
    None, os.fsencode(os.getenv("JAY_FONT", "Anton-Regular.ttf"))
)
logo = cairo.ImageSurface.create_from_png(
    io.BytesIO(sp.check_output(["rsvg-convert", "images/shadesofjay.svg"]))
)
K = "#161323"
W = "#fff9e9"
L = "#d4ff36"
P = "#ff618f"
B = "#9982ff"
A = "#50edda"
G = "#393546"
O = "#ff692c"


def color(h):
    c.set_source_rgb(*(v / 255 for v in bytes.fromhex(h[1:])))


def fill(h, w=0):
    color(h)
    c.fill_preserve()
    if w:
        color(K)
        c.set_line_width(w)
        c.stroke()
    else:
        c.new_path()


def move(x, y, s=1, a=0):
    c.save()
    c.translate(x, y)
    c.rotate(a)
    c.scale(s, s)


def dot(x, y, r, h, w=0, ry=None):
    c.save()
    c.translate(x, y)
    c.scale(r, ry or r)
    c.arc(0, 0, 1, 0, tau)
    c.restore()
    fill(h, w)


def box(x, y, w, h, r, col, edge=0, clip=False):
    if r:
        for i, (u, v) in enumerate(
            [
                (x + w - r, y + r),
                (x + w - r, y + h - r),
                (x + r, y + h - r),
                (x + r, y + r),
            ]
        ):
            c.arc(u, v, r, (i - 1) * pi / 2, i * pi / 2)
        c.close_path()
    else:
        c.rectangle(x, y, w, h)
    if clip:
        c.clip()
    else:
        fill(col, edge)


def path(coords, h, w=0):
    c.move_to(*coords[0])
    for p in coords[1:]:
        (c.line_to if len(p) == 2 else c.curve_to)(*p)
    c.close_path()
    fill(h, w)


def line(points, h, w):
    for p in points:
        c.line_to(*p)
    color(h)
    c.set_line_width(w)
    c.stroke()


def txt(s, x, y, size, h=K, width=480, ui=False, left=False):
    move(x, y)
    c.select_font_face("DejaVu Sans" if ui else "Anton", 0, 1 if ui else 0)
    c.set_font_size(size)
    a, b, w, d, *_ = c.text_extents(s)
    c.scale(min(1, width / max(1, w)), 1)
    c.move_to(-a if left else -a - w / 2, -b - d / 2)
    color(h)
    c.show_text(s)
    c.new_path()
    c.restore()


def burst(x, y, r, h, n=12, a=0, ratio=0.73):
    path(
        [
            (
                x + r * (ratio if i % 2 else 1) * cos(pi * i / n + a),
                y + r * (ratio if i % 2 else 1) * sin(pi * i / n + a),
            )
            for i in range(n * 2)
        ],
        h,
        3,
    )


def clamp(x):
    return min(1, max(0, x))


def ease(x):
    return 1 - (1 - clamp(x)) ** 3


def pop(x):
    return max(0.001, 1 - exp(-10 * max(0, x)) * cos(15 * max(0, x)))


def tag(s, x, y, w, h=L, a=-0.06):
    move(x, y, 1, a)
    box(-w / 2 + 4, -18, w, 46, 23, K)
    box(-w / 2, -23, w, 46, 23, h, 3)
    txt(s, 0, 0, 20, K, w - 28, True)
    c.restore()


def bird(t, flip=0, bored=False):
    # Board rotates about its long axis, the trucks follow the deck.
    f = sin(pi * flip)
    move(0, 0, 1, -0.19 * sin(tau * flip))
    z = cos(tau * flip)
    for x in [-78, 78]:
        for side in [-1, 1]:
            y = 19 * z + side * 23 * sin(tau * flip)
            dot(x, y, 14, W, 4)
            dot(x, y, 6, K)
            line([(x, y), (x + 5 * cos(22 * t), y + 5 * sin(22 * t))], P, 2)
    move(0, 0)
    c.scale(1, max(0.23, abs(z)))
    path(
        [
            (-126, -13),
            (-112, 7, -99, 9, -86, 9),
            (86, 9),
            (110, 9, 122, -6, 126, -13),
            (120, -18),
            (94, -4),
            (-94, -4),
            (-120, -18),
        ],
        P if z > 0 else L,
        5,
    )
    c.restore()
    c.restore()
    move(0, -44 * f + 3 * sin(t * 12), 1, -0.08 - 0.15 * f)
    for x in [-36, 32]:
        line([(x, -56), (x - 4, -14), (x + 15, -14)], K, 15)
        line([(x, -56), (x - 4, -14), (x + 15, -14)], O, 8)
    path([(-66, -65), (-149, -108), (-135, -84), (-156, -86), (-76, -47)], B, 5)
    path(
        [
            (-103, -99),
            (-16, -99, -51, -179, 28, -184),
            (111, -195, 67, -129, 86, -102),
            (108, 14, -70, -3, -103, -99),
        ],
        "#a998ff",
        5,
    )
    path([(-31, -101), (16, -68, 59, -83, 78, -105), (78, -124), (5, -153)], A, 4)
    move(-30, -88, 1, 0.26 + 0.85 * f + 0.07 * sin(12 * t))
    path(
        [
            (19, 1),
            (9, -46, -51, -33, -97, 0),
            (-94, 12, -77, 13, -64, 9),
            (-69, 32, -46, 25, -37, 20),
            (-26, 42, 21, 26, 19, 1),
        ],
        "#7052df",
        5,
    )
    line([(-50, -8), (-25, -14)], K, 4)
    c.restore()
    move(29 + 9 * sin(t * 11), -161 + 4 * cos(t * 11), 1, 0.09 * sin(t * 6))
    dot(0, 0, 59, B, 5)
    path([(42, -3), (89, 18), (39, 24)], O, 5)
    line([(47, 13), (80, 17)], K, 3)
    dot(17, -6, 32, W, 4)
    dot(27, -5, 12, K)
    dot(30, -10, 4, W)
    if bored or t % 2 < 0.09:
        path([(-15, -2), (-16, -52, 52, -52, 49, -2)], B, 4)
    # Red cap
    move(-21, -46, 1, -0.22)
    path([(-52, 3), (-49, -55, 29, -54, 43, 3)], P, 5)
    box(-83, -3, 127, 13, 6, P, 5)
    dot(-9, -39, 6, P, 3)
    txt("J", -5, -19, 22, W)
    c.restore()
    c.restore()
    c.restore()


def worm(t):
    for j in range(8):
        x = sin(t * 6 + j * 0.64) * 18
        dot(x, 70 - j * 17, 28, P, 4)
    dot(x, -65, 53, P, 5)
    for u in [-19, 19]:
        dot(x + u, -78, 17, W, 3)
        dot(x + u + 4, -77, 6, K)
    dot(x, -42, 13, K, 0, 4 + 11 * abs(sin(19 * t)))
    for u in [-1, 1]:
        box(x + u * 54 - 12, -96, 24, 56, 11, K)
    line([(53, 62), (53, -6)], K, 10)
    box(31, -50, 44, 72, 22, G, 5)
    for i in range(4):
        line([(41, i * 10 - 35), (65, i * 10 - 35)], W, 3)


def skate(t, flip=0, bored=False):
    color(A)
    c.paint()
    dot(137, 100, 66, L)
    for j in range(9):
        x = ((j * 110 - t * 92) % 990) - 510
        box(x, 75 - (j % 3) * 24, 105, 160, 0, "#32cdbc")
        for k in range(3):
            box(x + 10 + 24 * k, 89 - (j % 3) * 24, 14, 19, 0, A)
    box(-500, 174, 1000, 200, 0, W)
    line([(-500, 174), (500, 174)], K, 4)
    for i in range(7):
        x = (i * 165 - 430 * t) % 1155 - 580
        line([(x, 184 + 18 * (i % 4)), (x + 65, 184 + 18 * (i % 4))], K, 3)
    dot(0, 211, 125, K, 0, 9)
    move(0, 183 - 47 * sin(pi * flip), 0.95 - 0.26 * sin(pi * flip))
    bird(t, flip, bored)
    c.restore()


def tap(x, y, d):
    if 0 < d < 0.47:
        c.arc(x, y, 12 + 54 * ease(d * 2), 0, tau)
        color(W)
        c.set_line_width(7 * (1 - d / 0.47))
        c.stroke()
        dot(x, y, 13 * (1 - d / 0.47), W)


def panel(x, y, w, h):
    box(x + 7, y + 9, w, h, 26, K)
    box(x, y, w, h, 26, K, 3)


def scene(i, t):
    bg = [L, B, P, A, L, P, B, L][i]
    color(bg)
    c.paint()
    for j in range(4):
        move(
            [25, 504, 24, 505][j],
            [105, 322, 734, 854][j] + 14 * sin(t * 4 + j),
            1,
            t * 0.55 + j,
        )
        burst(0, 0, 24 + 9 * j, W, 4, 0, 0.26)
        c.restore()
    titles = [
        ("WAIT FOR", "100%?"),
        ("PLAY WHILE", "IT DOWNLOADS."),
        ("SKIP TO", "THE FLIP."),
        ("SAVED IT?", "GO OFFLINE."),
        ("HIDE TITLES", "BY KEYWORD."),
        ("BLOCK A", "CREATOR."),
        ("DELETE", "PLAYED VIDEOS."),
    ]
    if i < 7:
        for j, s in enumerate(titles[i]):
            move(
                270,
                149 + j * 109,
                pop(t + 0.105 - j * 0.085),
                -0.05 + 0.013 * sin(5 * t + j),
            )
            if j:
                txt(s, 3, 5, 111, K, 448)
            txt(s, 0, 0, 111, W if j else K, 448)
            c.restore()
    if i == 0:
        move(270, 670, 1.34 * pop(t + 0.02), -0.04)
        dot(0, 34, 144, K, 0, 12)
        bird(0, 0, True)
        c.restore()
        move(435, 387, pop(t - 0.6), 0.14)
        burst(0, 0, 81, P, 14, t * 0.5)
        txt("NAH.", 0, 0, 44)
        c.restore()
        tag("ShadesOfJay", 270, 789, 205, W)
    if i in [1, 2, 3]:
        move(270, 551, 1 + 0.016 * sin(t * 4), 0.017 * sin(4 * t))
        panel(-225, -194, 450, 401)
        move(0, -61)
        box(-218, -123, 436, 246, 21, K, clip=True)
        c.scale(0.71, 0.71)
        c.translate(0, -66)
        flip = clamp((t - 1.13) / 1.36) if i == 2 else 0
        skate(0 if i == 1 and t < 0.32 else t + i * 3, flip)
        c.restore()
        txt("Kickflip 101", -193, 101, 24, W, 290, True, True)
        txt(
            f"0:{int([0, t, 0.0 + 48 + max(0, t - 1) if t > 0.75 else 3, 51 + t][i]):02}"
            + " / 1:00",
            132,
            101,
            16,
            W,
            155,
            True,
        )
        box(-194, 143, 388, 8, 4, G)
        p = [0, 0.08 + 0.21 * t / 3, 0.29 + 0.14 * t / 3, 1][i]
        box(-194, 143, 388 * p, 8, 4, W)
        if i == 2 and t > 0.75:
            box(116, 143, 76 * clamp((t - 0.75) / 2), 8, 4, W)
        x = -194 + 388 * (
            (0.8 + max(0, t - 1) * 0.016)
            if i == 2 and t > 0.75
            else [0.0, t * 0.016, 0.05, 0.86 + t * 0.016][i]
        )
        box(-194, 143, x + 195, 8, 4, "#50505c" if i == 2 and t > 0.75 else P)
        dot(x, 147, 10, P)
        if i == 2:
            tap(116, 147, t - 0.75)
        if i == 1 and t < 0.42:
            dot(0, -61, 49, K)
            path([(-12, -84), (23, -61), (-12, -38)], W)
            tap(0, -61, t - 0.21)
        c.restore()
        tag(
            [
                "",
                f"Downloading   {int(p * 100)}%",
                "Fetches that part first",
                "100%   /   On device",
            ][i],
            270,
            815,
            306,
            L if i != 3 else W,
        )
        if i == 2 and 1.34 < t < 2.69:
            move(398, 390, pop(t - 1.34), 0.15)
            burst(0, 0, 80, L)
            txt("YOO!", 0, 0, 39)
            c.restore()
        if i == 3:
            move(410, 414, pop(t - 0.22))
            dot(0, 0, 63, W, 4)
            for r in [20, 36, 52]:
                c.arc(0, 23, r, -2.3, -0.84)
                color(K)
                c.set_line_width(8)
                c.stroke()
            dot(0, 23, 5, K)
            line([(-32, -36), (32, 36)], O, 9)
            c.restore()
    if i in (4, 5, 6):
        move(266, 568, 1, 0.025 * sin(t * 3))
        panel(-219, -206, 438, 424)
        txt(
            ["Feed filters", "Worm FM", "Downloads"][i - 4],
            -193,
            -163,
            28,
            W,
            350,
            True,
            True,
        )
        if i == 5:
            move(0, 17, 1 - ease((t - 1.62) / 0.49) * 0.995, 5 * ease((t - 1.62) / 0.5))
            dot(0, -12, 116, L)
            worm(t)
            c.restore()
            if t > 1.86:
                move(0, -2, pop(t - 1.86), -0.12)
                burst(0, 0, 130, A)
                txt("BYE!", 0, 0, 78)
                c.restore()
        else:
            for j, s in enumerate(
                ["Podcast #812", "Kickflip 101", "Podcast #813"]
                if i == 4
                else ["Kickflip 101", "Ollie school", "Beak tricks"]
            ):
                gone = ease((t - 1.5 - 0.13 * j) / 0.51) if j != 1 else 0
                move(
                    740 * gone,
                    (-9 if i == 4 else -79)
                    + j * 86
                    - (85 * ease((t - 1.7) / 0.5) if j == 1 else 0),
                    1,
                    gone * 0.55,
                )
                box(-196, -38, 392, 76, 14, G)
                move(-130, 0)
                box(-56, -31, 112, 62, 9, K, clip=True)
                if i == 4 and j != 1:
                    color(L)
                    c.paint()
                    c.scale(0.34, 0.34)
                    worm(t)
                else:
                    c.scale(0.19, 0.19)
                    c.translate(0, -66)
                    skate(t + j)
                c.restore()
                txt(s, -56, -5, 21, W, 235, True, True)
                if i == 6:
                    box(-56, 18, 217 if j != 1 else 33, 5, 2, P)
                c.restore()
        if i == 4:
            box(-195, -119, 390, 61, 15, L)
            txt("Hide matching", -178, -89, 18, K, 166, True, True)
            txt(
                "podcast"[: int(clamp((t - 0.25) / 0.83) * 7)] + "|",
                89,
                -89,
                23,
                K,
                151,
                True,
            )
        else:
            box(-188, 135, 376, 61, 30, P if t < 1.51 else A)
            txt(
                ("Block Creator" if i == 5 else "Delete played")
                if t < 1.91
                else ("Blocked" if i == 5 else "2 videos deleted"),
                0,
                165,
                23,
                K,
                330,
                True,
            )
            tap(108, 167, t - 1.49)
            if i == 6 and 0.52 < t < 1.56:
                box(-198, 5, 396, 198, 22, W)
                txt("Delete 2 played videos?", 0, 57, 25, K, 361, True)
                txt("Cancel", -95, 163, 21, K, 150, True)
                box(17, 130, 168, 63, 30, P)
                txt("Delete", 101, 162, 22, K, 145, True)
            if i == 6:
                tap(110, 162, t - 0.35)
        c.restore()
    if i == 7:
        move(270, 353, pop(t + 0.02), -0.1 + 0.055 * sin(4 * t))
        burst(0, 0, 252, P, 17, t * 0.23, 0.76)
        c.scale(0.58, 0.58)
        c.set_source_surface(logo, -256, -256)
        c.paint()
        c.restore()
        move(270, 628, pop(t - 0.17), -0.045)
        txt("ShadesOfJay", 0, 0, 100, K, 474)
        c.restore()
        tag("A Grayjay fork for Android", 270, 735, 359, W, 0.025)
        txt("unmb.pw/shadesofjay", 270, 818, 25, K, 450, True)
    if t > 2.78 and i < 7:
        move(270, 1320 - 1420 * ease((t - 2.78) / 0.33), 1, -0.14)
        box(-450, 0, 900, 1200, 0, K)
        box(-450, 24, 900, 1200, 0, [L, B, P, A, L, P, B, L][i + 1])
        c.restore()


def render(n, scale):
    global c
    surf = cairo.ImageSurface(cairo.FORMAT_RGB24, 540 * scale, 960 * scale)
    c = cairo.Context(surf)
    c.scale(scale, scale)
    c.set_line_join(1)
    c.set_line_cap(1)
    scene(n // 90, n % 90 / 30)
    return surf


if __name__ == "__main__":
    if "proof" in sys.argv:
        for i in range(8):
            render(i * 90 + 52, 1).write_to_png(f"{i}.png")
    else:
        for n in range(720):
            sys.stdout.buffer.write(render(n, 2).get_data())
