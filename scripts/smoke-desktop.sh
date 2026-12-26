#!/usr/bin/env bash
# Verify that the packaged Linux application opens a visible window under Xvfb.
set -euo pipefail
root=$(cd "$(dirname "$0")/.." && pwd)
package=${1:-"$root/desktop/build/compose/binaries/main/deb/popcorntime_1.0.0_amd64-with-vlc.deb"}
for command in dpkg-deb xvfb-run xauth xwininfo timeout; do
    command -v "$command" >/dev/null || { echo "Missing command: $command" >&2; exit 1; }
done
[[ -f "$package" ]] || { echo "Package not found: $package" >&2; exit 1; }
temporary=$(mktemp -d)
trap 'rm -rf "$temporary"' EXIT
mkdir -p "$temporary/home"
dpkg-deb -x "$package" "$temporary/package"
export PLAN0_SMOKE_DIR="$temporary"
timeout 45s xvfb-run -a bash <<'EOF'
set -euo pipefail
export HOME="$PLAN0_SMOKE_DIR/home" XDG_CONFIG_HOME="$PLAN0_SMOKE_DIR/home/config"
export XDG_DATA_HOME="$PLAN0_SMOKE_DIR/home/data" JAVA_TOOL_OPTIONS="-Duser.home=$HOME"
export SKIKO_RENDER_API=SOFTWARE_COMPAT
"$PLAN0_SMOKE_DIR/package/opt/popcorntime/bin/PopcornTime" > "$PLAN0_SMOKE_DIR/application.log" 2>&1 &
application=$!
trap 'kill "$application" 2>/dev/null || true; wait "$application" 2>/dev/null || true' EXIT
for attempt in $(seq 1 25); do
    if ! kill -0 "$application" 2>/dev/null; then
        cat "$PLAN0_SMOKE_DIR/application.log" >&2
        exit 1
    fi
    window=$(xwininfo -name 'Popcorn Time' 2>/dev/null || true)
    if grep -Eq 'Width: (1[0-9][0-9][0-9]|[6-9][0-9][0-9])' <<< "$window" &&
       grep -q 'Map State: IsViewable' <<< "$window"; then
        echo 'Packaged desktop window opened successfully.'
        exit 0
    fi
    sleep 1
done
cat "$PLAN0_SMOKE_DIR/application.log" >&2
echo 'The desktop window did not become visible.' >&2
exit 1
EOF
