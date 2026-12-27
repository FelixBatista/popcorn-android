#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
set -euo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
launcher="$root/web/server/build/install/popcorntime-web/bin/popcorntime-web"
state_dir="${XDG_STATE_HOME:-$HOME/.local/state}/popcorntime-web"
pid_file="$state_dir/server.pid"
log_file="$state_dir/server.log"
export WEB_HOST="${WEB_HOST:-0.0.0.0}"
export WEB_PORT="${WEB_PORT:-8787}"

server_is_running() {
    local pid="$1" args
    [[ "$pid" =~ ^[0-9]+$ ]] || return 1
    args="$(ps -ww -p "$pid" -o args= 2>/dev/null || true)"
    [[ "$args" == *"org.popcorntime.web.MainKt"* ]]
}

read_server_pid() {
    [[ -f "$pid_file" ]] && cat "$pid_file" || true
}

server_is_healthy() {
    python3 - "$WEB_HOST" "$WEB_PORT" <<'PY'
import sys
import urllib.request

host, port = sys.argv[1:]
if host in ("0.0.0.0", "::"):
    host = "127.0.0.1"
if ":" in host:
    host = f"[{host}]"
try:
    opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
    with opener.open(f"http://{host}:{port}/api/health", timeout=1) as response:
        import json
        sys.exit(0 if json.load(response).get("status") == "ok" else 1)
except (OSError, ValueError):
    sys.exit(1)
PY
}

start_server() {
    local pid
    pid="$(read_server_pid)"
    if server_is_running "$pid"; then
        echo "Popcorn Time Web já está em execução (PID $pid)."
        return
    fi
    if [[ ! -x "$launcher" ]]; then
        echo "Distribuição ausente. Execute ./gradlew :web-server:installDist" >&2
        return 1
    fi
    if ! [[ "$WEB_PORT" =~ ^[0-9]+$ ]] || (( 10#$WEB_PORT < 1 || 10#$WEB_PORT > 65535 )); then
        echo "WEB_PORT deve estar entre 1 e 65535." >&2
        return 1
    fi
    command -v setsid >/dev/null || { echo "O comando setsid é necessário." >&2; return 1; }
    umask 077
    mkdir -p "$state_dir"
    nohup setsid "$launcher" >>"$log_file" 2>&1 </dev/null &
    pid=$!
    printf '%s\n' "$pid" >"$pid_file"
    for ((attempt = 0; attempt < 60; attempt++)); do
        if server_is_running "$pid" && server_is_healthy; then
            echo "Popcorn Time Web iniciado em http://127.0.0.1:$WEB_PORT (PID $pid)."
            echo "Log: $log_file"
            return
        fi
        if ! kill -0 "$pid" 2>/dev/null; then
            break
        fi
        sleep 0.5
    done
    if server_is_running "$pid"; then
        kill "$pid" 2>/dev/null || true
    fi
    rm -f "$pid_file"
    echo "Não foi possível iniciar o servidor. Consulte $log_file." >&2
    return 1
}

stop_server() {
    local pid
    pid="$(read_server_pid)"
    if ! server_is_running "$pid"; then
        rm -f "$pid_file"
        echo "Popcorn Time Web não está em execução."
        return
    fi
    kill "$pid"
    for ((attempt = 0; attempt < 40; attempt++)); do
        if ! server_is_running "$pid"; then
            rm -f "$pid_file"
            echo "Popcorn Time Web encerrado."
            return
        fi
        sleep 0.5
    done
    echo "O servidor ainda está encerrando (PID $pid)." >&2
    return 1
}

case "${1:-}" in
    start) start_server ;;
    stop) stop_server ;;
    restart) stop_server; start_server ;;
    status)
        pid="$(read_server_pid)"
        if server_is_running "$pid"; then
            echo "Popcorn Time Web em execução (PID $pid)."
        else
            echo "Popcorn Time Web não está em execução."
            exit 1
        fi
        ;;
    *) echo "Uso: $0 {start|stop|restart|status}" >&2; exit 2 ;;
esac
