# libtorrent and HotSpot both install signal handlers. Chain them on Linux.
case "$(uname -s)" in
    Linux*)
        jsig_home=${JAVA_HOME:-}
        if [ -z "$jsig_home" ]; then
            jsig_java=$(command -v "$JAVACMD")
            if command -v readlink >/dev/null 2>&1; then
                jsig_java=$(readlink -f "$jsig_java" 2>/dev/null || printf '%s\n' "$jsig_java")
            fi
            case "$jsig_java" in
                */bin/java) jsig_home=${jsig_java%/bin/java} ;;
            esac
        fi
        if [ ! -r "$jsig_home/lib/libjsig.so" ]; then
            jsig_home=$("$JAVACMD" -XshowSettings:properties -version 2>&1 |
                sed -n 's/^[[:space:]]*java\.home = //p')
        fi
        jsig_path=$jsig_home/lib/libjsig.so
        if [ -r "$jsig_path" ]; then
            jsig_existing=$(printf '%s' "${LD_PRELOAD:-}" | tr ' ' ':')
            case ":$jsig_existing:" in
                *":$jsig_path:"*) ;;
                *) LD_PRELOAD="$jsig_path${LD_PRELOAD:+:$LD_PRELOAD}"; export LD_PRELOAD ;;
            esac
        else
            printf '%s\n' 'Aviso: libjsig.so não encontrado no JDK. O motor torrent pode interferir nos sinais da JVM.' >&2
        fi
        ;;
esac
