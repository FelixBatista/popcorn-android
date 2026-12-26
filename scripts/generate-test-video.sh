#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
set -euo pipefail
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
ffmpeg -hide_banner -loglevel error -f lavfi -i 'testsrc2=size=160x90:rate=15' \
  -t 15 -an -c:v libx264 -profile:v baseline -pix_fmt yuv420p -preset veryfast -crf 28 \
  -movflags +faststart -y "$root/mobile/src/androidTest/assets/synthetic-playback.mp4"
