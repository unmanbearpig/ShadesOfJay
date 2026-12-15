"""Fifty Shades of Quack. Render with promo/render-quack."""

import spot as s
from spot import box, dot, path, line, txt, move, color, ease, clamp, pop
import cairo, os, sys
from math import pi, tau, sin, cos, exp

assert s.fc.FcConfigAppFontAddFile(None, os.fsencode(os.environ["GOTH_FONT"]))
K = s.K = "#09070d"
W = "#ffede3"
R = "#ff244d"
H = "#ff7aa1"
D = "#390821"


def grad(y, h, colors):
    g = cairo.LinearGradient(0, y, 0, y + h)
    for i, col in enumerate(colors):
        g.add_color_stop_rgb(
            i / (len(colors) - 1), *(v / 255 for v in bytes.fromhex(col[1:]))
        )
    c.set_source(g)


def steel(y, h):
    grad(y, h, ["#696173", "#fffaff", "#b6a5b5", "#514358", "#fffafa", "#978294"])


def ring(x, y, r, w, ry=None, a=0):
    move(x, y, 1, a)
    c.save()
    c.scale(r, ry or r)
    c.arc(0, 0, 1, 0, tau)
    c.restore()
    c.set_line_width(w + 3)
    color(K)
    c.stroke_preserve()
    steel(-r, 2 * r)
    c.set_line_width(w)
    c.stroke()
    c.restore()


def sparkle(x, y, z):
    move(x, y, max(0.01, z))
    path([(0, -20), (3, -3), (13, 0), (3, 3), (0, 20), (-3, 3), (-13, 0), (-3, -3)], W)
    c.restore()


def gothic(label, y, height, w=460, pink=False):
    move(270, y)
    c.select_font_face("UnifrakturCook")
    c.set_font_size(100)
    x, b, l, h, *_ = c.text_extents(label)
    c.scale(min(w / l, height / h * 1.12), height / h)
    c.move_to(-x - l / 2, -b - h / 2)
    c.text_path(label)
    color(K)
    c.set_line_width(6)
    c.stroke_preserve()
    if pink:
        grad(-h / 2, h, ["#ffacbd", "#ff4366", "#ff1744"])
    else:
        grad(-h / 2, h, ["#fffdf3", "#fff7fe", "#c4aabb", "#fffaff"])
    c.fill()
    c.restore()


def chain(x, y, a, n):
    move(x, y, 1, a)
    for i in range(n):
        ring(0, i * 21, 10 if i % 2 else 4, 4, 15)
    c.restore()


def chapel(t, i):
    color(K)
    c.paint()
    move(270, 474, 1 + 0.035 * sin(t * 3))
    g = cairo.RadialGradient(0, 0, 4, 0, 0, 395)
    for stop, r, b in [
        (0, 0.97, 0.18),
        (0.48, 0.59, 0.12),
        (0.8, 0.16, 0.08),
        (1, 0.034, 0.05),
    ]:
        g.add_color_stop_rgb(stop, r, 0.013, b)
    c.set_source(g)
    c.paint()
    move(0, 0, 1, t * 0.055 * (-1) ** i)
    for j in range(16):
        move(0, 0, 1, j * pi / 8)
        c.move_to(0, -54)
        c.curve_to(9, -158, 86, -165, 0, -267)
        c.curve_to(-86, -165, -9, -158, 0, -54)
        color(D)
        c.set_line_width(6)
        c.stroke()
        dot(0, -216, 10, D)
        line([(0, -225), (0, -265)], D, 3)
        c.restore()
    for r in [269, 281, 292, 147]:
        c.arc(0, 0, r, 0, tau)
        color(D)
        c.set_line_width(5)
        c.stroke()
    c.restore()
    c.restore()
    for j in range(44):
        x = (j * 137 + 14 * sin(t + j)) % 540
        y = (j * 79 - t * (16 + j % 9 * 6)) % 960
        dot(x, y, 1 + j % 3 * 0.45, "#881438" if j % 3 else R)
    for side in [-1, 1]:
        chain(270 + side * 218, -24, -side * (0.205 + 0.047 * sin(t * 3)), 19)
        chain(270 + side * 289, 696, side * (0.48 + 0.07 * cos(t * 3)), 16)


def wing(t, side):
    move(side * 43, 22, 1, side * (0.18 + 0.32 * sin(9 * t)))
    c.scale(side, 1)
    path(
        [
            (0, 6),
            (55, -97, 104, -106, 161, -115),
            (127, -75, 127, -41, 162, -8),
            (106, -18, 104, 6, 111, 31),
            (75, 8, 57, 32, 58, 59),
            (36, 34, 12, 41, 0, 53),
        ],
        K,
        4,
    )
    for x, y in [(154, -13), (108, 24), (58, 52)]:
        c.move_to(13, 18)
        c.curve_to(72, -92, 80, -52, x, y)
        color("#741933")
        c.set_line_width(3)
        c.stroke()
    c.restore()


def duck(t, spread=True):
    if spread:
        for side in [-1, 1]:
            wing(t, side)
    # lacquered bath toy
    c.move_to(-74, 16)
    c.curve_to(-130, 20, -132, -20, -153, 7)
    c.curve_to(-147, 118, -69, 130, 39, 115)
    c.curve_to(140, 100, 114, 21, 73, 7)
    c.close_path()
    grad(0, 120, ["#ffbd35", "#ffce36", "#ee7314", "#ae2414"])
    c.fill()
    path(
        [(-94, 38), (-74, 103, 4, 100, 12, 58), (-12, 71, -68, 54, -94, 38)],
        "#fa9b15",
        3,
    )
    line([(-78, 55), (-49, 67)], "#ffe26d", 4)
    move(17, -46, 1, 0.085 * sin(t * 6))
    c.arc(0, 0, 82, 0, tau)
    grad(-82, 164, ["#fff49b", "#ffc627", "#ff9a0a", "#dc490c"])
    c.fill()
    for side in [-1, 1]:
        move(side * 49, -52, 1, side * 0.2)
        c.scale(side, 1)
        path([(-22, -8), (9, -27, 19, -41, 14, -75), (53, -41, 36, -5, 19, 13)], K, 3)
        path([(17, -57), (26, -42, 28, -36, 24, -21)], "#985468")
        c.restore()
    path(
        [
            (-82, -32),
            (-8, -10, 35, -16, 79, -37),
            (82, 3, 76, 22, 49, 21),
            (16, 17, 11, 9, -7, 20),
            (-63, 38, -76, 4, -82, -32),
        ],
        K,
        3,
    )
    for x in [-21, 52]:
        move(x, -1, 1, 0.16 if x < 0 else -0.16)
        dot(0, 0, 19, W, 0, max(0.7, 12 * clamp(abs(t % 2 - 0.4) * 11)))
        if abs(t % 2 - 0.4) > 0.055:
            dot(4, 0, 9, K)
            dot(7, -4, 2.8, W)
        c.restore()
    line([(-68, -20), (-46, -16)], "#827587", 3)
    gape = 4 + max(0, sin(t * 11)) * 14
    dot(29, 37, 49, K, 3, gape)
    dot(29, 37 + gape, 43, "#ed4413", 3, 11)
    for x in [1, 52]:
        path([(x, 33), (x + 6, 54), (x + 13, 32)], W, 2)
    path(
        [
            (-26, 30),
            (5, 28, 16, 4, 39, 18),
            (59, 32, 89, 23, 87, 32),
            (77, 50, -21, 49, -26, 30),
        ],
        "#ff6525",
        3,
    )
    dot(34, 25, 3, K)
    c.restore()
    box(-54, 13, 137, 32, 10, K, 3)
    for x in [-40, -19, 48, 68]:
        path([(x - 7, 24), (x, 14), (x + 7, 24), (x, 33)], W)
        path([(x, 14), (x + 7, 24), (x, 33)], "#706877")
    ring(15, 43, 19, 6)
    sparkle(30, 53, 0.52 + 0.45 * sin(t * 7))


def label(st, y=782):
    txt(st, 270, y, 32, W, 446)


def bar(y, p, played):
    box(73, y, 394, 9, 4, "#544251")
    box(73, y, 394 * p, 9, 4, W)
    box(73, y, 394 * played, 9, 4, R)
    ring(73 + 394 * played, y + 5, 12, 5)


def stage(i, t):
    chapel(t, i)
    heads = [
        ("Fifty Shades", "of Quack"),
        ("Premature", "Playback"),
        ("Skip the", "foreplay."),
        ("Unplug", "me, baby."),
        ("My safe word", "is “crypto”."),
        ("Block me,", "Daddy."),
        ("Aftercare", "for your phone."),
        ("ShadesOfJay", "Get forked."),
    ]
    if i != 7:
        for j, title in enumerate(heads[i]):
            move(270, 145 + 99 * j, 0.87 + 0.13 * pop(t + 0.09 - 0.19 * j))
            c.translate(-270, 0)
            gothic(title, 0, 78 if not j else 87, 446, bool(j))
            c.restore()
    if i in (0, 1, 2, 3, 7):
        flip = ease((t - 0.8) / 0.92) if i == 2 else 0
        zoom = [1.03, 0.83 + 0.39 * ease(t / 1.8), 0.82, 0.9, 0, 0, 0, 0.98][i]
        angle = [0.15, 0.0, 0, pi + 0.23 * sin(4 * t), 0, 0, 0, 0][i]
        if i == 3:
            for u in [-1, 1]:
                chain(270 + u * 191, 305, -u * 0.32, 11)
        if i == 2:
            for j in range(16):
                move(270, 480, 1, tau * j / 16 + flip * pi)
                line([(172, 0), (174 + 94 * sin(pi * flip), 0)], H, 2)
                c.restore()
        move(
            270,
            482 + 12 * sin(6 * t) - 27 * sin(pi * flip) - (26 if i == 1 else 0),
            zoom * (0.84 + 0.16 * pop(t + 0.03)),
            angle + 0.07 * sin(4 * t) + tau * flip,
        )
        duck(t + i * 3)
        c.restore()
        for j in range(3):
            sparkle(
                [105, 425, 120][j], [397, 576, 550][j], 0.65 + 0.61 * sin(6 * t + j * 2)
            )
    if i == 0:
        for x in [160, 380]:
            ring(x, 672, 37, 10)
            box(x - 17, 624, 34, 17, 4, K)
            dot(x, 632, 4, W)
        move(270, 696, 1, -pi / 2)
        for j in range(-3, 4):
            ring(0, 22 * j, 6 if j % 2 else 11, 5, 15)
        c.restore()
        label("SHADESOFJAY", 798)
    if i in (1, 2, 3):
        p = [0, 0.06 + t * 0.09, 0.33 + t * 0.055, 1][i]
        q = [
            0,
            0.018 + t * 0.03,
            0.11 + 0.64 * ease((t - 0.8) / 0.25) + t * 0.012,
            0.89 + t * 0.024,
        ][i]
        box(50, 627, 440, 112, 24, K)
        txt(
            [
                "",
                "Downloading",
                "Seeking" if 0.8 < t < 1.25 else "Downloading",
                "Saved offline",
            ][i],
            74,
            658,
            21,
            W,
            275,
            True,
            True,
        )
        txt(f"{int(p * 100)}%", 414, 658, 20, H, 92, True)
        bar(697, p, min(q, p))
        if i == 2 and t > 0.82:
            box(373, 697, 5 + 81 * clamp((t - 0.82) / 1.86), 9, 4, W)
            ring(73 + 394 * q, 702, 12, 5)
        label(
            [
                "",
                "PLAY WHILE IT DOWNLOADS",
                "SEEK AHEAD MID-DOWNLOAD",
                "WATCH WITHOUT WI-FI",
            ][i],
            807,
        )
        if i == 3:
            move(392, 389, pop(t - 0.16), 0.15)
            dot(0, 0, 55, K)
            for r in [19, 33, 46]:
                c.arc(0, 18, r, -2.31, -0.83)
                color(W)
                c.set_line_width(6)
                c.stroke()
            dot(0, 18, 5, W)
            line([(-30, -33), (30, 33)], R, 8)
            c.restore()
    if i in (4, 5, 6):
        move(270, 492, 1, 0.025 * sin(t * 4))
        if i == 5:
            move(
                0,
                -8,
                (1 - 0.997 * ease((t - 1.38) / 0.65)),
                5 * ease((t - 1.38) / 0.65),
            )
            duck(t)
            c.restore()
            if t > 1.64:
                move(0, 0, pop(t - 1.64), -0.16)
                box(-158, -59, 316, 118, 7, R)
                txt("DUCK OFF", 0, 0, 74, K, 280)
                c.restore()
            txt("Count Quackula", 0, 142, 26, W, 390, True)
        else:
            for j, title in enumerate(
                ["Crypto tips", "Goth yoga", "Crypto news"]
                if i == 4
                else ["Bat hair day", "Goth yoga", "OnlyFangs"]
            ):
                gone = ease((t - 1.36 - j * 0.115) / 0.51) if j != 1 else 0
                move(
                    680 * gone,
                    -54 + 93 * j - 93 * (j == 1) * ease((t - 1.54) / 0.51),
                    1,
                    0.4 * gone,
                )
                box(-205, -42, 410, 84, 14, K)
                move(-145, 4, 0.275, 0.26 * sin(t * 5 + j))
                duck(t + j, False)
                c.restore()
                txt(title, -83, -5, 24, W, 257, True, True)
                if i == 6:
                    box(-83, 21, 55 if j == 1 else 245, 5, 2, R)
                c.restore()
            if i == 4:
                box(-205, -163, 410, 58, 12, K)
                txt("Hide matching", -183, -134, 19, W, 189, True, True)
                txt(
                    "crypto"[: int(6 * clamp((t - 0.16) / 0.77))] + "|",
                    110,
                    -134,
                    23,
                    H,
                    144,
                    True,
                )
            else:
                txt("Downloads", 0, -138, 29, W, 352, True)
        if i != 4:
            box(-165, 188, 330, 61, 30, R if t < 1.42 else W)
            txt(
                (
                    ["Block Creator", "Delete played"][i - 5]
                    if t < 1.9
                    else ["Blocked", "2 videos deleted"][i - 5]
                ),
                0,
                218,
                24,
                K,
                294,
                True,
            )
            if i == 6 and 0.55 < t < 1.43:
                box(-193, 51, 386, 196, 21, W)
                txt("Delete 2 played videos?", 0, 104, 23, K, 351, True)
                txt("Cancel", -90, 206, 20, K, 138, True)
                box(15, 177, 169, 58, 29, R)
                txt("Delete", 98, 206, 21, K, 128, True)
            if 1.35 < t < 1.67:
                ring(102, 211, 12 + 140 * (t - 1.35), 4)
        c.restore()
        label(
            ["FILTER TITLES BY KEYWORD", "BLOCK A CREATOR", "DELETE PLAYED VIDEOS"][
                i - 4
            ],
            812,
        )
    if i == 7:
        gothic("ShadesOfJay", 171, 99, 472)
        gothic("Get forked.", 709, 86, 428, True)
        txt("A GRAYJAY FORK FOR ANDROID", 270, 266, 23, W, 404)
        txt("unmb.pw/shadesofjay", 270, 815, 24, W, 405, True)
        move(270, 577, 0.166, 0.09 * sin(t * 5))
        c.set_source_surface(s.logo, -256, -256)
        c.paint()
        c.restore()
    if i < 7 and t > 2.74:
        for side in [-1, 1]:
            move(270 + side * 525 * (1 - ease((t - 2.74) / 0.31)), 480, 1, 0.23)
            box(0 if side == 1 else -580, -800, 580, 1600, 0, K)
            chain(0, -660, 0, 65)
            c.restore()


def render(n, scale):
    global c
    f = cairo.ImageSurface(cairo.FORMAT_RGB24, 540 * scale, 960 * scale)
    c = s.c = cairo.Context(f)
    c.scale(scale, scale)
    c.set_line_join(1)
    c.set_line_cap(1)
    stage(n // 90, n % 90 / 30)
    return f


if __name__ == "__main__":
    if len(sys.argv) > 1:
        for i in range(8):
            render(i * 90 + 58, 1).write_to_png(f"{sys.argv[1]}/{i}.png")
    else:
        for n in range(720):
            sys.stdout.buffer.write(render(n, 2).get_data())
