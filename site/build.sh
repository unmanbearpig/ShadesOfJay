#!/usr/bin/env bash
# Builds the page into dist/: the HTML, the logo, the feature video and stills from the footage.
# The footage in video/footage/ is not in git; see README.md.
set -euo pipefail
cd "$(dirname "$0")"
here=$PWD
mkdir -p dist video/out

python3 video/music.py
python3 video/render.py

cp index.html dist/index.html
cp ../images/shadesofjay.svg dist/logo.svg
cp video/out/shadesofjay.mp4 dist/shadesofjay.mp4
ffmpeg -v error -y -ss 9.5 -i video/out/shadesofjay.mp4 -frames:v 1 -q:v 3 dist/poster.jpg

# shot <name> <recording> <second> <top of the 1080x1620 window>
shot() {
  ffmpeg -v error -y -ss "$3" -i "video/footage/$2" -frames:v 1 \
    -vf "crop=1080:1620:0:$4,scale=540:810:flags=lanczos" -c:v libwebp -quality 82 "dist/shot-$1.webp"
}
shot play      s1_sintel.mp4   20.0 0
shot seek      s2_bbb.mp4      25.0 0
shot chapters  s4_chapters.mp4 55.5 140
shot downloads s5_delete.mp4   1.5  130

ls -la "$here/dist"
