#!/usr/bin/env bash
# Build the Debian package with the VLC runtime dependencies required for playback.
set -euo pipefail
root=$(cd "$(dirname "$0")/.." && pwd)
cd "$root"
command -v dpkg-deb >/dev/null
./gradlew :desktop:packageDeb --console=plain
package="$root/desktop/build/compose/binaries/main/deb/popcorntime_1.0.0_amd64.deb"
[[ -f "$package" ]] || { echo "Missing package: $package" >&2; exit 1; }
temporary=$(mktemp -d)
trap 'rm -rf "$temporary"' EXIT
dpkg-deb --raw-extract "$package" "$temporary/package"
python3 - "$temporary/package/DEBIAN/control" <<'PY'
from pathlib import Path
import sys
path = Path(sys.argv[1])
text = path.read_text()
lines = text.splitlines()
for index, line in enumerate(lines):
    if line.startswith('Depends:'):
        lines[index] = line + ', libvlc5, vlc-plugin-base, vlc-plugin-video-output'
        break
else:
    lines.append('Depends: libvlc5, vlc-plugin-base, vlc-plugin-video-output')
path.write_text('\n'.join(lines) + '\n')
PY
dpkg-deb --root-owner-group --build "$temporary/package" "$temporary/popcorntime-with-vlc.deb"
mv "$temporary/popcorntime-with-vlc.deb" "${package%.deb}-with-vlc.deb"
echo "${package%.deb}-with-vlc.deb"
