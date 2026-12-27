#!/usr/bin/env bash
set -euo pipefail

usage() {
    printf '%s\n' 'Uso: probe-metadata.sh [--compile-only | --run]' \
        'A compilação é offline. --run consulta provedores e abre sessões torrent públicas.' \
        'POPCORN_WEB_DISTRIBUTION pode apontar para outra distribuição instalada.'
}

mode=${1:---compile-only}
if [[ $# -gt 1 || ( "$mode" != --compile-only && "$mode" != --run ) ]]; then
    usage >&2
    exit 2
fi

script_dir=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
repo_dir=$(cd -- "$script_dir/../.." && pwd)
distribution=${POPCORN_WEB_DISTRIBUTION:-"$repo_dir/web/server/build/install/popcorntime-web"}
lib_dir="$distribution/lib"
if [[ ! -f "$lib_dir/web-server.jar" || ! -f "$lib_dir/torrent-engine.jar" || ! -f "$lib_dir/shared-desktop.jar" ]]; then
    printf '%s\n' 'Distribuição ausente ou incompleta. Gere-a com ./gradlew :web-server:installDist.' >&2
    exit 1
fi
if [[ -n ${JAVA_HOME:-} ]]; then
    java_cmd="$JAVA_HOME/bin/java"
    javac_cmd="$JAVA_HOME/bin/javac"
else
    java_cmd=$(command -v java)
    javac_cmd=$(command -v javac)
fi
scratch=$(mktemp -d "${TMPDIR:-/tmp}/popcorn-probe.XXXXXXXX")
trap 'rm -rf -- "$scratch"' EXIT
"$javac_cmd" -cp "$lib_dir/*" -d "$scratch" "$script_dir/ProbeMetadata.java"
if [[ "$mode" == --compile-only ]]; then
    printf '%s\n' 'Probe compilado offline. Para executar a consulta de rede, use --run.'
    exit 0
fi
# Chain JVM and libtorrent signal handlers on Linux, as in the web launcher.
if [[ $(uname -s) == Linux* ]]; then
    java_home=$("$java_cmd" -XshowSettings:properties -version 2>&1 | sed -n 's/^[[:space:]]*java\.home = //p')
    jsig="$java_home/lib/libjsig.so"
    if [[ -r "$jsig" && ":${LD_PRELOAD:-}:" != *":$jsig:"* ]]; then
        export LD_PRELOAD="$jsig${LD_PRELOAD:+:$LD_PRELOAD}"
    fi
fi
# Keep JVM/native diagnostics in the temporary directory to avoid exposing endpoints.
if ! "$java_cmd" -cp "$scratch:$lib_dir/*" ProbeMetadata 2>"$scratch/stderr"; then
    printf '%s\n' 'O diagnóstico falhou. Consulte a versão da distribuição e a conectividade.' >&2
    exit 1
fi
