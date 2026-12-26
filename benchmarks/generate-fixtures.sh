#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
set -euo pipefail
root=$(cd "$(dirname "$0")/.." && pwd)
output=${1:-"$root/benchmarks/fixtures"}
profile=${2:-matrix}
ffmpeg=${FFMPEG:-ffmpeg}
mkdir -p "$output"
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
cat > "$work/captions.srt" <<'CAPTIONS'
1
00:00:01,000 --> 00:00:04,000
Synthetic subtitle sample

2
00:00:06,000 --> 00:00:09,000
Second subtitle sample
CAPTIONS
case "$profile" in
  smoke) size=320x180; rate=15; duration=60; codec=h264; prefix='' ;;
  matrix) size=1920x1080; rate=24; duration=120; codec=both; prefix='1080-' ;;
  long) size=1920x1080; rate=24; duration=7200; codec=both; prefix='long-1080-' ;;
  long-h264) size=1920x1080; rate=24; duration=7210; codec=h264; prefix='long-' ;;
  long-mkv) size=1920x1080; rate=24; duration=7210; codec=h264; prefix='long-multitrack-' ;;
  4k) size=3840x2160; rate=24; duration=120; codec=hevc; prefix='4k-' ;;
  *) echo 'Use smoke, matrix, long, long-h264, long-mkv or 4k.' >&2; exit 1 ;;
esac
encode() {
  local kind=$1 extension=$2
  local -a video
  if [[ $kind == h264 ]]; then
    video=(-c:v libx264 -preset veryfast -pix_fmt yuv420p -crf 24 -threads 4)
    if [[ $profile == long-h264 ]]; then
      video=(-c:v libx264 -preset veryfast -pix_fmt yuv420p -b:v 2200k -maxrate 2600k -bufsize 4400k -threads 2)
    fi
    if [[ $profile == long-mkv ]]; then
      video=(-c:v libx264 -preset veryfast -pix_fmt yuv420p -crf 26 -maxrate 2600k -bufsize 5200k -threads 4)
    fi
  else
    video=(-c:v libx265 -preset ultrafast -pix_fmt yuv420p10le -x265-params 'pools=4:frame-threads=2:log-level=error' -crf 25 -tag:v hvc1)
    [[ $extension == mkv ]] && video=(-c:v libx265 -preset ultrafast -pix_fmt yuv420p10le -x265-params 'pools=4:frame-threads=2:log-level=error' -crf 25)
  fi
  local -a tracks=(-map 0:v -map 1:a -c:a aac -b:a 128k)
  if [[ $extension == mkv ]]; then
    tracks=(-map 0:v -map 1:a -map 2:a -map 3:s -c:a aac -b:a 128k -c:s srt -metadata:s:a:0 language=eng -metadata:s:a:1 language=por)
  fi
  "$ffmpeg" -hide_banner -loglevel error -y -f lavfi -i "testsrc2=size=$size:rate=$rate" \
    -f lavfi -i 'sine=frequency=440:sample_rate=48000' -f lavfi -i 'sine=frequency=660:sample_rate=48000' \
    -i "$work/captions.srt" -t 12 "${tracks[@]}" "${video[@]}" "$work/segment.$extension"
  "$ffmpeg" -hide_banner -loglevel error -y -stream_loop -1 -i "$work/segment.$extension" \
    -t "$duration" -map 0 -c copy "$output/plan1-$prefix$kind.$extension"
}
if [[ $profile == long-mkv ]]; then
  encode h264 mkv
elif [[ $codec == h264 || $codec == both ]]; then
  encode h264 mp4
fi
if [[ $codec == hevc || $codec == both ]]; then encode hevc mkv; fi
