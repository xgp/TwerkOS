#!/bin/bash
# Cuts the landing page's clips (site/assets/clips) from the narrated videos, which are not kept in
# the repository: local/media/migration/migration.mp4, local/media/narration/walkthrough.mp4,
# local/media/dsync/dsync.mp4 and the feature videos' local/media/<feature>/<feature>.mp4
# (tools/media/README.md). Each clip is muted, 1.25x speed, cropped to 1070x680 above the captions.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
M="$ROOT/local/media/migration/migration.mp4"
W="$ROOT/local/media/narration/walkthrough.mp4"
D="$ROOT/local/media/dsync/dsync.mp4"
F() { echo "$ROOT/local/media/$1/$1.mp4"; }
OUT="$ROOT/site/assets/clips"
mkdir -p "$OUT"
clip() { # name source start seconds crop-x
  ffmpeg -v error -y -ss "$3" -t "$4" -i "$2" -an \
    -vf "crop=1070:680:$5:0,setpts=PTS/1.25,scale=960:-2:flags=lanczos,fps=24" \
    -c:v libx264 -preset slow -crf 30 -pix_fmt yuv420p -movflags +faststart "$OUT/$1.mp4"
  ffmpeg -v error -y -ss 0.4 -i "$OUT/$1.mp4" -frames:v 1 -q:v 4 "$OUT/$1.jpg"
}
# two cuts of one source, joined: name source start1 seconds1 start2 seconds2 crop-x
clip2() {
  ffmpeg -v error -y -ss "$3" -t "$4" -i "$2" -ss "$5" -t "$6" -i "$2" -an \
    -filter_complex "[0:v][1:v]concat=n=2:v=1[v];[v]crop=1070:680:$7:0,setpts=PTS/1.25,scale=960:-2:flags=lanczos,fps=24[o]" \
    -map "[o]" -c:v libx264 -preset slow -crf 30 -pix_fmt yuv420p -movflags +faststart "$OUT/$1.mp4"
  ffmpeg -v error -y -ss 0.4 -i "$OUT/$1.mp4" -frames:v 1 -q:v 4 "$OUT/$1.jpg"
}
# the migration, without the main sidebar
clip import "$M" 78.5 13 210
clip connect "$M" 52 21 210
clip live "$M" 104 14 210
clip cutover "$M" 204 15 210
# the walkthrough
clip signin "$W" 63 12 105
clip admin "$W" 33 13 0
clip keycloak "$W" 99.5 14 0
# Directory Sync: a directory made in the admin UI, then the IT admin's idp-wizard
clip2 dsync "$D" 47 8.5 69 9.5 210
# Single Sign-On: the IT admin's wizard at Keycloak's first step, then a sign-in through the IdP
clip2 sso "$(F sso)" 65 6 123 10.5 140
# Roles and permissions: the Admin role given billing:manage, then Dana made Admin and Kestrel's
# billing page opening (times of the take in local/media/rbac; check them after a new take)
clip2 rbac "$(F rbac)" 47.5 3.5 72 8 120
