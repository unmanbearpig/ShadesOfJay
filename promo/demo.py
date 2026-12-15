"""Animated close-ups of the fork's workflows, with fictional channel data."""

import cairo, sys
from math import sin, cos, pi
import os, io
from PIL import Image, ImageOps
import spot as s
from spot import box, line, move, dot, path, txt, color, ease, clamp

K, W, R, H = "#0a101b", "#f6f9ff", "#5196ff", "#91c1ff"

for f in ["regular", "bold"]:
    assert s.fc.FcConfigAppFontAddFile(
        None, f"app/src/main/res/font/inter_{f}.ttf".encode()
    )
G = "#b3c2d7"
A = "#73abff"
B = "#2d63ed"
F = "#151e2b"
M = "#303c50"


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
    box(27, 221, 486, 499, 24, "#38465c")
    box(30, 224, 480, 493, 22, F)
    ui(title, 53, 266, 29, W, 394, True)


def headline(i, a, b):
    ui("ShadesOfJay", 34, 77, 21, W, 280, True)
    ui(f"0{i + 1}   /   07", 418, 77, 17, H, 89, True)
    ui(a, 33, 159, 36, W, 474, True)
    ui(b, 270, 784, 23, H, 466, False, True)
    for j in range(7):
        box(34 + j * 69, 852, 59, 4, 2, R if j <= i else M)


def photo(key):
    with Image.open(os.path.join(os.environ["DEMO_WORK"], key + ".jpg")) as image:
        data = io.BytesIO()
        ImageOps.fit(image.convert("RGB"), (1152, 648)).save(data, format="PNG")
        data.seek(0)
        return cairo.ImageSurface.create_from_png(data)


photos = [
    photo(k)
    for k in [
        "1464822759023-fed622ff2c3b",
        "1470770841072-f978cf4d019e",
        "1441974231531-c6227db76b6e",
        "1470252649378-9c29740c9fa8",
    ]
]


def poster(x, y, w, h, j, t=0):
    move(x, y)
    box(0, 0, w, h, 9, K, clip=True)
    zoom = 1.03 + 0.014 * t
    c.translate(w * 0.5, h * 0.5)
    c.scale(zoom * w / 1152, zoom * h / 648)
    c.set_source_surface(photos[j], -576, -324)
    c.paint()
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
    row(414, 0, "Alpine Landscapes", "Field Journal")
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
        ui("Lake basin", 69, 265, 18, W, 104, True)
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
    ui("Alpine Landscapes", 53, 604, 26, W, 428, True)
    ui("Field Journal", 54, 657, 19, G, 208)
    ui("Auto" if auto else "1080p", 410, 658, 18, A, 72, True)


def first(t):
    if t < 6:
        headline(
            0,
            "Play during download",
            "Tap the video under Downloading"
            if t < 2.1
            else f"Playing   ·   {int(8 + 3.2 * (t - 2.1))}% downloaded",
        )
        if t < 2.1:
            download(t)
            tap(289, 418, t - 1.91)
        else:
            player(t)
    else:
        headline(
            1,
            "Seek ahead",
            "White sections are saved on this device"
            if t < 7.7
            else (
                "Select 0:48 on the timeline"
                if t < 8.9
                else "The selected section downloads first"
            ),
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
        "Automatic downloads",
        [
            "Enable downloads while watching",
            "Open a supported video on Wi-Fi",
            "The video saves as you watch",
        ][int(t > 2.55) + int(t > 4.19)],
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
        ui("Alpine Landscapes", 52, 607, 26, W, 417, True)
        ui("Field Journal", 52, 651, 20, G)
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
        "Chapters from timestamps",
        "Timestamps in the video description"
        if t < 2.4
        else (
            "Select a chapter to start playback"
            if t < 4.14
            else "Chapters also work offline"
        ),
    )
    start("Description" if t < 2.4 else "Chapters")
    if t < 4.14:
        ui("Alpine Landscapes", 52, 336, 23, W, 417, True)
        for j, (stamp, title) in enumerate(
            [
                ("0:00", "Mountain ranges"),
                ("0:21", "First light"),
                ("0:48", "Lake basin"),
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
        "Filter video titles",
        "Enter a keyword to hide matching titles"
        if t < 3
        else (
            "Review the matches before saving"
            if t < 6
            else "Two matching videos hidden"
        ),
    )
    titles = ["Weekly report", "Forest ecology", "Market report"]
    if t < 5.95:
        start("Add filter" if t < 4.72 else "Global feed filters")
        ui("All subscriptions", 53, 310, 19, G)
        if t < 4.72:
            chip(52, 365, 193, "Hide matching")
            chip(254, 365, 230, "Show only matching", False)
            typed = "report"[: int(clamp((t - 0.92) / 1.45) * 6)]
            ui(typed + "|", 56, 426, 26, W, 381, True)
            line([(52, 449), (479, 449)], A, 2)
            ui(f"Matches {2 if typed else 0} of 3", 52, 478, 18, A, 350, True)
            for j, title in enumerate(titles):
                y = 518 + 39 * j
                hidden = typed and typed in title.lower()
                ui(title, 53, y, 20, G if hidden else W, 274)
                if hidden:
                    line([(53, y), (53 + [134, 0, 131][j], y)], H, 2)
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
            ui("HIDE    report", 54, 380, 22, W, 331, True)
            ui("hides 2", 392, 380, 18, H)
            ui("+ Add filter", 54, 458, 21, A)
            ui("Showing 1 of 3 · 2 hidden", 54, 548, 21, W, 415, True)
        ui("Cancel", 238, 662, 20, G)
        chip(350, 662, 129, "Apply" if t < 4.72 else "Save")
        tap(414, 660, t - (4.56 if t < 4.72 else 5.8))
    else:
        start("Subscriptions")
        row(382, 2, titles[1], "Natural History")
        ui("Feed filters saved", 172, 644, 20, A, 306, True)


def clean(t, block):
    active = t < (3.52 if block else 4.28)
    if block:
        headline(
            5,
            "Block a creator",
            "Open the video options menu"
            if t < 1.65
            else (
                "Select Block Creator"
                if active
                else "The channel is hidden after refresh"
            ),
        )
    else:
        headline(
            6,
            "Remove watched videos",
            "Two videos watched to the end"
            if t < 1.96
            else (
                "Review the file size and confirm"
                if active
                else "1.2 GB freed   ·   Unfinished video retained"
            ),
        )
    start("Home" if block else "Downloads")
    if not block:
        chip(307, 266, 181, "Delete played", False)
    for j, title in enumerate(["First Light", "Forest ecology", "Alpine Landscapes"]):
        if active or j == 1:
            row(
                369 + (j if active else 0) * 119,
                [3, 2, 0][j],
                title,
                (
                    ["Field Journal", "Natural History", "Field Journal"]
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
            ui("First Light", 61, 469, 25, W, 375, True)
            ui("Add to playlist", 61, 539, 22)
            ui("Block Creator", 61, 610, 23, W, 305, True)
            ui("Hide everywhere except their channel page", 61, 650, 18, G, 417)
            tap(238, 612, t - 3.36)
        elif t < 4.13:
            box(33, 302, 473, 399, 10, F)
            c.arc(270, 490, 22, t * 7, t * 7 + 4)
            color(A)
            c.set_line_width(4)
            c.stroke()
        else:
            ui("Field Journal blocked", 270, 624, 22, A, 403, True, True)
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
    c = s.c = cairo.Context(surface)
    c.scale(scale, scale)
    c.set_line_join(1)
    c.set_line_cap(1)
    t = n / 30
    gradient = cairo.LinearGradient(0, 0, 540, 960)
    gradient.add_color_stop_rgb(0, 0.075, 0.126, 0.206)
    gradient.add_color_stop_rgb(0.54, 0.036, 0.059, 0.096)
    gradient.add_color_stop_rgb(1, 0.021, 0.034, 0.059)
    c.set_source(gradient)
    c.paint()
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
        move(270, 327, 0.31 + 0.012 * ease((t - 45) / 2))
        c.set_source_surface(s.logo, -256, -256)
        c.paint()
        c.restore()
        ui("ShadesOfJay", 270, 491, 51, W, 468, True, True)
        ui("A Grayjay fork for Android", 270, 556, 25, G, 455, False, True)
        ui("unmb.pw/shadesofjay", 270, 732, 24, H, 445, True, True)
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
        for n in range(
            int(os.getenv("FIRST_FRAME", 0)), int(os.getenv("END_FRAME", 1440))
        ):
            sys.stdout.buffer.write(frame(n, 2).get_data())
