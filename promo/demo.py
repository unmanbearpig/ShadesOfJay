"""Animated close-ups of the fork's workflows, with fictional channel data."""

import cairo, sys
from math import sin, cos, pi
import quack as q
import spot as s
from spot import box, line, move, dot, path, txt, color, ease, clamp
from quack import K, W, R, H, duck, gothic, ring

for f in ["regular", "bold"]:
    assert s.fc.FcConfigAppFontAddFile(
        None, f"app/src/main/res/font/inter_{f}.ttf".encode()
    )
G = "#adadb5"
A = "#73abff"
B = "#2d63ed"
F = "#1d1d1d"
M = "#343439"


def ui(label, x, y, size=22, col=W, width=420, bold=False, center=False):
    move(x, y)
    c.select_font_face("Inter", 0, int(bold))
    c.set_font_size(size)
    a, b, w, h, *_ = c.text_extents(label)
    c.scale(min(1, width / max(w, 1)), 1)
    c.move_to(-a - (w / 2 if center else 0), -b - h / 2)
    color(col)
    c.show_text(label)
    c.new_path()
    c.restore()


def tap(x, y, t):
    if -0.35 < t < 0.48:
        z = clamp(t / 0.48)
        c.arc(x, y, 17 + 31 * z, 0, 2 * pi)
        c.set_source_rgba(1, 0.95, 1, 1 - z)
        c.set_line_width(4)
        c.stroke()
        dot(x, y, 10 * (1 - z), R)


def chip(x, y, w, label, active=True):
    box(x, y - 21, w, 42, 21, B if active else M)
    ui(label, x + w / 2, y, 18, W, w - 18, True, True)


def start(title):
    box(27, 221, 486, 499, 24, "#792542")
    box(30, 224, 480, 493, 22, F)
    ui(title, 53, 266, 29, W, 394, True)


def headline(i, a, b):
    gothic("ShadesOfJay", 72, 37, 266)
    txt(a, 270, 155, 55, W, 471)
    txt(b, 270, 786, 36, H, 454)
    for j in range(7):
        box(79 + j * 56, 858, 46, 5, 2, R if j <= i else M)


def poster(x, y, w, h, j, t=0):
    move(x, y)
    box(0, 0, w, h, 9, K, clip=True)
    c.scale(w / 440, h / 248)
    color(["#650b2a", "#271756", "#034c5a", "#914414"][j])
    c.paint()
    dot(220, 120, 107, ["#ff2757", "#9269ff", "#00c5bb", "#ffd436"][j])
    for k in range(8):
        q.sparkle(
            (71 * k + 24 + t * 52) % 440,
            41 + (k * 37) % 164,
            0.7 + 0.3 * sin(t * 8 + k),
        )
    move(220 + 40 * sin(3 * t), 127 + 9 * cos(t * 6), 0.83, 0.19 * sin(t * 5))
    if j == 0:
        duck(t)
    if j == 1:
        move(0, 89, 0.76)
        s.bird(t, clamp(t % 2 - 0.45))
        c.restore()
    if j == 2:
        s.worm(t)
    if j == 3:
        for side in [-1, 1]:
            move(81 * side, 0, 0.61, side * 0.3)
            duck(t, False)
            c.restore()
    c.restore()
    c.restore()


def row(y, j, title, sub, watch=None, menu=False):
    poster(51, y - 40, 139, 79, j)
    ui(title, 205, y - 17, 21, W, 238, True)
    ui(sub, 205, y + 18, 18, G, 246)
    if watch is not None:
        box(51, y + 34, 139, 5, 2, M)
        box(51, y + 34, 139 * watch, 5, 2, R)
    if menu:
        for k in range(3):
            dot(477, y - 9 + 9 * k, 3, W)


def download(t, auto=False):
    start("Downloads")
    ui("Downloading", 52, 335, 24, W, 300, True)
    row(414, 0, "Fifty Shades of Quack", "Count Quackula")
    ui("Auto" if auto else "1080p", 54, 495, 18, A, 110, True)
    ui("Keep" if auto else "Cancel", 405, 495, 19, A, 76, True)
    progress(0.08 if not auto else 0.12 + 0.09 * t, 549)
    line([(51, 614), (483, 614)], M, 2)
    ui("Downloaded", 52, 655, 23, W, 250, True)


def progress(p, y):
    ui(f"{int(100 * p)}%", 53, y, 24, W, 86, True)
    box(137, y - 5, 344, 10, 5, M)
    box(137, y - 5, 344 * p, 10, 5, A)


def player(t, late=False, auto=False):
    start("")
    poster(38, 232, 464, 261, int(late), t)
    if late:
        box(56, 249, 127, 32, 8, K)
        ui("The flip", 69, 265, 18, W, 104, True)
    pos = 48 + max(0, t - 8.85) if late else max(0, t - 2.1)
    ui(f"0:{int(pos):02} / 1:00", 54, 520, 19, W, 222, True)
    for x in [446, 456]:
        box(x, 510, 6, 20, 1, W)
    box(54, 550, 432, 9, 4, "#505056")
    received = 0.08 + max(0, t - 2.1) * 0.032
    box(54, 550, 432 * received, 9, 4, W)
    if late:
        box(399, 550, 86 * clamp((t - 8.26) / 3.4), 9, 4, W)
    x = 54 + 432 * pos / 60
    box(54, 550, (345 if late else 0) + 1, 9, 0, "#393943")
    box(54, 550, 432 * min(pos / 60, received), 9, 4, R)
    if late and x > 400:
        box(399, 550, x - 399, 9, 3, R)
    dot(x, 554, 10, R)
    ui("Fifty Shades of Quack", 53, 604, 26, W, 428, True)
    ui("Count Quackula", 54, 657, 19, G, 208)
    ui("Auto" if auto else "1080p", 410, 658, 18, A, 72, True)


def first(t):
    if t < 6:
        headline(
            0,
            "PLAY WHILE IT DOWNLOADS",
            "TAP THE UNFINISHED VIDEO"
            if t < 2.1
            else f"PLAYING  /  {int(8 + 3.2 * (t - 2.1))}% DOWNLOADED",
        )
        if t < 2.1:
            download(t)
            tap(289, 418, t - 1.91)
        else:
            player(t)
    else:
        headline(
            1,
            "SEEK PAST THE DOWNLOAD",
            "WHITE = ALREADY ON YOUR PHONE"
            if t < 7.7
            else ("JUMP TO 0:48" if t < 8.9 else "THAT PART DOWNLOADS FIRST"),
        )
        player(t, t > 8.25)
        tap(399, 554, t - 8.2)
        if 8.25 < t < 8.85:
            box(38, 232, 464, 261, 9, K)
            c.arc(270, 363, 28, t * 9, t * 9 + 4)
            color(W)
            c.set_line_width(5)
            c.stroke()
        if t > 8.87:
            line([(398, 583), (398, 574), (484, 574), (484, 583)], H, 3)


def automatic(t):
    headline(
        2,
        "AUTO-DOWNLOAD ON WI-FI",
        ["TURN IT ON IN DOWNLOAD SETTINGS", "OPEN A VIDEO", "IT SAVES WHILE YOU WATCH"][
            int(t > 2.55) + int(t > 4.19)
        ],
    )
    if t < 2.55:
        start("Settings  /  Downloads")
        ui("Download videos you watch", 51, 367, 23, W, 343, True)
        ui("On Wi-Fi, a video you open downloads", 51, 425, 20, G, 426)
        ui("and plays from the download.", 51, 456, 20, G)
        box(416, 352, 66, 32, 16, B if t > 1.4 else M)
        dot(432 + 34 * ease((t - 1.4) / 0.26), 368, 14, W)
        line([(51, 511), (481, 511)], M, 2)
        ui("Import downloads from folder", 51, 572, 22, W, 414, True)
        tap(454, 364, t - 1.4)
    elif t < 4.2:
        start("Home")
        poster(48, 310, 444, 249, 0)
        ui("Fifty Shades of Quack", 52, 607, 26, W, 417, True)
        ui("Count Quackula", 52, 651, 20, G)
        tap(270, 441, t - 3.99)
    else:
        player(2.1 + t - 4.2, False, True)
        box(38, 578, 464, 130, 12, F)
        ui("Downloading", 53, 609, 21, W, 289, True)
        chip(390, 611, 92, "Auto")
        progress(0.08 + 0.12 * (t - 4.2), 668)


def chapters(t):
    headline(
        3,
        "CHAPTERS FROM TIMESTAMPS",
        "IN THE VIDEO DESCRIPTION"
        if t < 2.4
        else ("TAP A CHAPTER" if t < 4.14 else "JUMP STRAIGHT THERE OFFLINE"),
    )
    start("Description" if t < 2.4 else "Chapters")
    if t < 4.14:
        ui("Fifty Shades of Quack", 52, 336, 23, W, 417, True)
        for j, (stamp, title) in enumerate(
            [
                ("0:00", "Meet the Count"),
                ("0:21", "Wax on, quack off"),
                ("0:48", "The flip"),
            ]
        ):
            y = 411 + 98 * j
            if t < 2.4:
                ui(stamp, 55, y, 24, A, 95, True)
                ui(title, 147, y, 23)
            else:
                poster(52, y - 38, 130, 74, [0, 3, 1][j])
                ui(title, 202, y - 14, 21, W, 261, True)
                ui(stamp, 202, y + 18, 19, A)
        tap(276, 608, t - 3.98)
    else:
        player(t + 4.75, True)
        box(54, 550, 432, 9, 4, W)
        box(54, 550, 345 + (t - 4) * 7, 9, 4, R)
        dot(399 + (t - 4) * 7, 554, 10, R)
        box(352, 629, 137, 61, 4, F)
        ui("Offline", 398, 659, 18, A, 86, True)


def filters(t):
    headline(
        4,
        "FILTER TITLES BY KEYWORD",
        "MY SAFE WORD IS “CRYPTO”"
        if t < 3
        else ("PREVIEW BEFORE YOU SAVE" if t < 6 else "2 HIDDEN  /  1 LEFT"),
    )
    titles = ["Crypto for vampires", "Goth yoga", "Crypto after dark"]
    if t < 5.95:
        start("Add filter" if t < 4.72 else "Global feed filters")
        ui("All subscriptions", 53, 310, 19, G)
        if t < 4.72:
            chip(52, 365, 193, "Hide matching")
            chip(254, 365, 230, "Show only matching", False)
            typed = "crypto"[: int(clamp((t - 0.92) / 1.45) * 6)]
            ui(typed + "|", 56, 426, 26, W, 381, True)
            line([(52, 449), (479, 449)], A, 2)
            ui(f"Matches {2 if typed else 0} of 3", 52, 478, 18, A, 350, True)
            for j, title in enumerate(titles):
                y = 518 + 39 * j
                hidden = typed and j != 1
                ui(title, 53, y, 20, G if hidden else W, 274)
                if hidden:
                    line([(53, y), (53 + [185, 0, 168][j], y)], H, 2)
                ui(
                    "Hidden" if hidden else "Shown",
                    390,
                    y,
                    18,
                    H if hidden else W,
                    88,
                    True,
                )
        else:
            ui("HIDE    crypto", 54, 380, 22, W, 331, True)
            ui("hides 2", 392, 380, 18, H)
            ui("+ Add filter", 54, 458, 21, A)
            ui("Showing 1 of 3 · 2 hidden", 54, 548, 21, W, 415, True)
        ui("Cancel", 238, 662, 20, G)
        chip(350, 662, 129, "Apply" if t < 4.72 else "Save")
        tap(414, 660, t - (4.56 if t < 4.72 else 5.8))
    else:
        start("Subscriptions")
        row(382, 2, titles[1], "Bat Club")
        ui("Feed filters saved", 172, 644, 20, A, 306, True)


def clean(t, block):
    active = t < (3.52 if block else 4.28)
    if block:
        headline(
            5,
            "BLOCK A CREATOR",
            "OPEN VIDEO OPTIONS"
            if t < 1.65
            else ("TAP BLOCK CREATOR" if active else "RELOAD  /  NO MORE COUNT"),
        )
    else:
        headline(
            6,
            "DELETE PLAYED DOWNLOADS",
            "2 FINISHED  /  1 HALF-WATCHED"
            if t < 1.96
            else (
                "CHECK THE SIZE, THEN CONFIRM"
                if active
                else "1.2 GB FREED  /  HALF-WATCHED STAYS"
            ),
        )
    start("Home" if block else "Downloads")
    if not block:
        chip(307, 266, 181, "Delete played", False)
    for j, title in enumerate(["OnlyFangs", "Goth yoga", "Fifty Shades of Quack"]):
        if active or j == 1:
            row(
                369 + (j if active else 0) * 119,
                [3, 2, 0][j],
                title,
                (
                    ["Count Quackula", "Bat Club", "Count Quackula"]
                    if block
                    else ["700 MB", "310 MB", "500 MB"]
                )[j],
                None if block else [1, 0.5, 1][j],
                block,
            )
    if block:
        if t < 1.65:
            tap(477, 369, t - 1.5)
        elif active:
            box(38, 429, 464, 280, 18, "#303035")
            ui("OnlyFangs", 61, 469, 25, W, 375, True)
            ui("Add to playlist", 61, 539, 22)
            ui("Block Creator", 61, 610, 23, W, 305, True)
            ui("Hide everywhere except their channel page", 61, 650, 18, G, 417)
            tap(238, 612, t - 3.36)
        elif t < 4.13:
            box(33, 302, 473, 399, 10, F)
            ring(270, 490, 22, 5)
        else:
            ui("Count Quackula blocked", 270, 624, 22, A, 403, True, True)
    elif t < 1.96:
        tap(411, 268, t - 1.8)
    elif active:
        c.set_source_rgba(0, 0, 0, 0.63)
        c.rectangle(33, 307, 474, 399)
        c.fill()
        box(48, 366, 444, 225, 19, "#303035")
        ui("Delete 2 played videos", 270, 423, 26, W, 398, True, True)
        ui("(1.2 GB)?", 270, 465, 26, W, 398, True, True)
        ui("Cancel", 160, 541, 20, G)
        chip(302, 541, 152, "Confirm")
        tap(375, 542, t - 4.14)
    else:
        ui("Deleted 2", 270, 629, 22, A, 352, True, True)


def frame(n, scale):
    global c
    surface = cairo.ImageSurface(cairo.FORMAT_RGB24, 540 * scale, 960 * scale)
    c = q.c = s.c = cairo.Context(surface)
    c.scale(scale, scale)
    c.set_line_join(1)
    c.set_line_cap(1)
    t = n / 30
    q.grad(0, 960, [K, "#540827", "#89042c", "#43051d", K])
    c.paint()
    for side in [-1, 1]:
        q.chain(270 + side * 227, -24, -side * (0.27 + 0.04 * sin(t * 3)), 11)
        q.chain(270 + side * 285, 703, side * 0.31, 16)
    if t < 12:
        first(t)
    elif t < 18:
        automatic(t - 12)
    elif t < 24:
        chapters(t - 18)
    elif t < 32:
        filters(t - 24)
    elif t < 38:
        clean(t - 32, True)
    elif t < 45:
        clean(t - 38, False)
    else:
        gothic("ShadesOfJay", 192, 93, 460)
        move(270, 429 + sin(t * 5) * 11, 0.61, 0.08 * sin(5 * t))
        c.set_source_surface(s.logo, -256, -256)
        c.paint()
        c.restore()
        gothic("Get forked.", 686, 76, 409, True)
        ui("unmb.pw/shadesofjay", 270, 798, 26, W, 437, True, True)
    return surface


if __name__ == "__main__":
    if len(sys.argv) > 1:
        for j, t in enumerate(
            [
                1.9,
                4,
                8.2,
                10.8,
                13.5,
                17.3,
                19.5,
                21.8,
                27.9,
                31,
                35,
                37,
                39,
                41,
                44,
                46,
            ]
        ):
            frame(round(t * 30), 1).write_to_png(f"{sys.argv[1]}/{j:02}.png")
    else:
        for n in range(1440):
            sys.stdout.buffer.write(frame(n, 2).get_data())
