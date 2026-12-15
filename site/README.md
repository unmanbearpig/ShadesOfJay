# The ShadesOfJay page and feature video

This folder holds the source of <https://unmb.pw/shadesofjay/> and of the video on it.

- `index.html` is the whole page: one file, no scripts, a bright and a dark theme that follow the system.
- `video/render.py` composes the video from screen recordings. `video/music.py` writes its music.
- `build.sh` renders the video and puts the page with its assets into `dist/`.
- `deploy.sh` uploads `dist/` to the web server. It needs the SSH host `unmb`.

```sh
./build.sh
./deploy.sh
```

`build.sh` needs Python 3 with numpy and Pillow, ffmpeg with libx264 and libwebp, and ImageMagick.

## Footage

The recordings live in `video/footage/` and stay out of git. `render.py` expects these files:

| File | What it shows |
| --- | --- |
| `s1_astra.mp4` | A video opens, plays while it downloads, then keeps playing in airplane mode |
| `s2_becky.mp4` | A seek ahead of the download |
| `s4_chapters.mp4` | The Downloads tab, a description with time stamps, the Chapters list |
| `s5_delete.mp4` | Delete played in the Downloads tab |

Each has a `.taps.json` next to it with the taps and their times, which `render.py` draws as rings.

They were recorded on an Android emulator with `agent-device record start --scope device --quality high`. The videos are YouTube videos of 26 to 76 minutes by Nerd Snipe, Dr. Becky, Perun and Julia Turc. On the emulator's network they download in 30 to 70 seconds, slow enough to show the progress, so the normal build filmed them.

To change the cut, edit `SCENES` in `render.py`. Each scene names the stretches of a recording it plays, their speed, and where the phone window sits on the 1080x2400 screen. `python3 video/render.py --stills 8 18.5` writes single frames to `video/out/` for a quick look.
