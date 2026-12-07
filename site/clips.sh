#!/bin/bash
# Cuts the landing page's clips (site/assets/clips) from the narrated videos, which are not kept in
# the repository: local/media/migration/migration.mp4 and local/media/narration/walkthrough.mp4
# (tools/media/README.md). Each clip is muted, 1.25x speed, cropped to 1070x680 above the captions.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
M="$ROOT/local/media/migration/migration.mp4"
W="$ROOT/local/media/narration/walkthrough.mp4"
OUT="$ROOT/site/assets/clips"
mkdir -p "$OUT"
clip() { # name source start seconds crop-x
  ffmpeg -v error -y -ss "$3" -t "$4" -i "$2" -an \
    -vf "crop=1070:680:$5:0,setpts=PTS/1.25,scale=960:-2:flags=lanczos,fps=24" \
    -c:v libx264 -preset slow -crf 30 -pix_fmt yuv420p -movflags +faststart "$OUT/$1.mp4"
  ffmpeg -v error -y -ss 0.4 -i "$OUT/$1.mp4" -frames:v 1 -q:v 4 "$OUT/$1.jpg"
}
# the migration, without the main sidebar
clip import "$M" 78.5 13 210
clip connect "$M" 52 21 210
clip live "$M" 104 14 210
clip sso "$M" 169 20 210
clip cutover "$M" 204 15 210
# the walkthrough
clip signin "$W" 63 12 105
clip admin "$W" 33 13 0
clip keycloak "$W" 99.5 14 0
