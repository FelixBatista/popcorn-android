#!/usr/bin/env python3
"""Exercita navegador, API, motor torrent e vídeo. Use --ray-gunn para o teste público."""

import argparse
import base64
import json
import os
from pathlib import Path
import shutil
import signal
import socket
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.request

ROOT = Path(__file__).resolve().parents[1]
DIST = ROOT / "web/server/build/install/popcorntime-web/bin/popcorntime-web"
CLASSPATH = ROOT / "web/server/build/torrent-browser-test-classpath.txt"
OPENER = urllib.request.build_opener(urllib.request.ProxyHandler({}))


def port():
    with socket.socket() as sock:
        sock.bind(("127.0.0.1", 0))
        return sock.getsockname()[1]


def request(base, path, method="GET", body=None, timeout=8, headers=None, raw=False):
    data = None if body is None else json.dumps(body).encode()
    h = dict(headers or {})
    if data is not None:
        h["Content-Type"] = "application/json"
    req = urllib.request.Request(base + path, data=data, method=method, headers=h)
    try:
        response = OPENER.open(req, timeout=timeout)
    except urllib.error.HTTPError as error:
        response = error
    with response:
        if raw:
            return response.status, response.headers, response.read(64)
        content = response.read()
        return response.status, json.loads(content) if content else {}


def wait_for(check, description, timeout=30):
    end = time.monotonic() + timeout
    while time.monotonic() < end:
        try:
            result = check()
            if result:
                return result
        except (OSError, ValueError, KeyError):
            pass
        time.sleep(0.25)
    raise RuntimeError("Tempo esgotado: " + description)


def stop(process):
    if process is None or process.poll() is not None:
        return
    try:
        os.killpg(process.pid, signal.SIGTERM)
        process.wait(timeout=12)
    except subprocess.TimeoutExpired:
        os.killpg(process.pid, signal.SIGKILL)
        process.wait()
    except ProcessLookupError:
        pass


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ray-gunn", action="store_true", help="Consulta o catálogo e uma fonte pública real")
    parser.add_argument("--source-index", type=int, default=1, help="Índice da fonte 360p, a partir de 1")
    parser.add_argument("--automatic", action="store_true", help="Testa a seleção automática em 360p")
    parser.add_argument("--screenshots", type=Path, help="Salva a tela de preparação da fixture sintética")
    args = parser.parse_args()
    if args.ray_gunn and args.screenshots:
        parser.error("Capturas estão disponíveis apenas para a fixture sintética")
    if args.automatic and not args.ray_gunn:
        parser.error("Use --automatic com --ray-gunn")
    if args.source_index < 1:
        parser.error("--source-index deve ser positivo")
    driver = shutil.which("geckodriver")
    java = shutil.which("java")
    if not driver or not java:
        parser.error("Java, Firefox e geckodriver são necessários")
    if args.ray_gunn and not DIST.is_file():
        parser.error("Gere :web-server:installDist antes do teste público")
    if not args.ray_gunn and not CLASSPATH.is_file():
        parser.error("Gere :web-server:torrentBrowserFixtureClasspath antes do teste local")

    start = time.monotonic()

    def log(message):
        print(f"{time.monotonic() - start:6.1f}s  {message}", flush=True)

    with tempfile.TemporaryDirectory(prefix="popcorn-torrent-browser-") as directory:
        temp = Path(directory)
        web_port, driver_port = port(), port()
        while web_port == driver_port:
            driver_port = port()
        web, wd = f"http://127.0.0.1:{web_port}", f"http://127.0.0.1:{driver_port}"
        env = {key: value for key, value in os.environ.items() if not key.startswith("WEB_")}
        env.update(WEB_HOST="127.0.0.1", WEB_PORT=str(web_port), WEB_DATA_DIR=str(temp / "data"))
        if args.ray_gunn:
            command = [str(DIST)]
        else:
            subprocess.run(
                [sys.executable, str(ROOT / "web/tests/prepare_fixture.py"), str(temp)],
                check=True, stdout=subprocess.DEVNULL,
            )
            # The browser must obtain the video through the peer, not an already downloaded file.
            (temp / "data/downloads/video.mp4").unlink()
            env.update(BROWSER_FIXTURE_DIR=str(temp), BROWSER_FIXTURE_PORT=str(web_port),
                       BROWSER_FIXTURE_WEB_ROOT=str(ROOT / "web/client"),
                       BROWSER_FIXTURE_VIDEO=str(temp / "video.mp4"))
            java_home = Path(java).resolve().parents[1]
            jsig = java_home / "lib/libjsig.so"
            if jsig.exists() and sys.platform.startswith("linux"):
                env["LD_PRELOAD"] = str(jsig) + (":" + env["LD_PRELOAD"] if env.get("LD_PRELOAD") else "")
            command = [java, "--add-modules=jdk.httpserver", "-cp", CLASSPATH.read_text(),
                       "org.popcorntime.web.TorrentBrowserFixtureKt"]
        env["JAVA_TOOL_OPTIONS"] = f"-Djava.io.tmpdir={temp} -XX:-CreateCoredumpOnCrash"
        server = browser = None
        browser_session = None
        try:
            with (temp / "server.log").open("w+") as server_log, (temp / "driver.log").open("w+") as driver_log:
                server = subprocess.Popen(command, env=env, stdout=server_log, stderr=subprocess.STDOUT,
                                          start_new_session=True)
                wait_for(lambda: request(web, "/api/health")[1].get("status") == "ok", "servidor", 25)
                log("Servidor isolado pronto")
                browser = subprocess.Popen([driver, "--port", str(driver_port)], stdout=driver_log,
                                           stderr=subprocess.STDOUT, start_new_session=True)
                wait_for(lambda: request(wd, "/status")[1]["value"]["ready"], "geckodriver", 20)
                log("Firefox usa sua política padrão de autoplay")
                status, result = request(wd, "/session", "POST", {"capabilities": {"alwaysMatch": {
                    "browserName": "firefox", "moz:firefoxOptions": {"args": ["-headless"], "prefs": {
                        "network.proxy.type": 1, "network.proxy.http": "127.0.0.1", "network.proxy.http_port": 9,
                        "network.proxy.ssl": "127.0.0.1", "network.proxy.ssl_port": 9,
                        "network.proxy.no_proxies_on": "127.0.0.1,localhost",
                        "network.trr.mode": 5, "app.update.enabled": False,
                        "datareporting.healthreport.uploadEnabled": False, "toolkit.telemetry.enabled": False,
                        "browser.safebrowsing.malware.enabled": False,
                        "browser.safebrowsing.phishing.enabled": False
                    }}
                }}}, timeout=60)
                if status != 200:
                    raise RuntimeError("Firefox não iniciou")
                browser_session = result["value"]["sessionId"]
                base = "/session/" + browser_session

                def execute(script, *values):
                    status, result = request(wd, base + "/execute/sync", "POST",
                                             {"script": script, "args": list(values)})
                    if status != 200:
                        raise RuntimeError("Falha na automação do navegador")
                    return result["value"]

                def click(selector):
                    status, result = request(wd, base + "/element", "POST",
                                             {"using": "css selector", "value": selector})
                    if status != 200:
                        raise RuntimeError("Elemento indisponível: " + selector)
                    node = result["value"]["element-6066-11e4-a52e-4f735466cecf"]
                    status, _ = request(wd, base + "/element/" + node + "/click", "POST", {})
                    if status != 200:
                        raise RuntimeError("Clique indisponível: " + selector)

                def exists(selector):
                    return execute("return !!document.querySelector(arguments[0])", selector)

                request(wd, base + "/window/rect", "POST", {"width": 390, "height": 900})
                request(wd, base + "/url", "POST", {"url": web}, timeout=20)
                wait_for(lambda: execute("return document.readyState === 'complete' && !!document.querySelector('#detail-dialog')"),
                         "interface", 20)
                execute("""
                    window.torrentE2E = { events: [], sessions: [], streams: [], attempts: [], firstFrame: false, expectedSource: null, wrongSource: false, titleId: null };
                    const d = window.torrentE2E, original = window.fetch.bind(window);
                    window.fetch = async (...args) => {
                        const path = new URL(args[0], location.href).pathname;
                        if (path === '/api/play') d.attempts.push(JSON.parse(args[1].body).sourceId);
                        if (path === '/api/play' && d.expectedSource &&
                            JSON.parse(args[1].body).sourceId !== d.expectedSource) {
                            d.wrongSource = true;
                            throw Error('Fonte diferente da selecionada');
                        }
                        const response = await original(...args);
                        if (path === '/api/catalog') {
                            try {
                                const data = await response.clone().json();
                                const match = (data.titles || []).find(t => /^ray gunn$/i.test(t.title || '') &&
                                    String(t.year || '').includes('2026')) ||
                                    (data.titles || []).find(t => /^ray gunn$/i.test(t.title || ''));
                                if (match) d.titleId = match.id;
                            } catch {}
                        }
                        if (['/api/streams', '/api/play', '/api/session'].includes(path)) {
                            let data = {}; try { data = await response.clone().json(); } catch {}
                            if (path === '/api/streams') {
                                d.streams = data.streams || [];
                            }
                            if (path === '/api/play' && data.sessionId) d.sessions.push(data.sessionId);
                            if (path !== '/api/streams') {
                                const event = {path, status: response.status, state: data.state,
                                    phase: data.phase, progress: data.progress, errorCode: data.errorCode,
                                    discovery: data.discovery};
                                const prev = d.events[d.events.length - 1];
                                if (!prev || JSON.stringify(prev.event) !== JSON.stringify(event))
                                    d.events.push({event, time: performance.now()});
                            }
                        }
                        return response;
                    };
                    const observed = new WeakSet();
                    const observeVideo = () => {
                        for (const video of document.querySelectorAll('video')) {
                            if (observed.has(video)) continue;
                            observed.add(video);
                            if (video.requestVideoFrameCallback)
                                video.requestVideoFrameCallback(() => { d.firstFrame = true; });
                        }
                    };
                    new MutationObserver(observeVideo).observe(document.documentElement, {childList:true, subtree:true});
                    observeVideo();
                """)
                if args.ray_gunn:
                    execute("location.hash = '#buscar?q=Ray+Gunn&type=movie'")
                    wait_for(lambda: execute("""
                        return !!window.torrentE2E.titleId && Array.from(document.querySelectorAll('[data-title-id]'))
                          .some(e => e.dataset.titleId === window.torrentE2E.titleId);
                    """), "Ray Gunn no catálogo", 60)
                    execute("""
                        Array.from(document.querySelectorAll('[data-title-id]')).find(e =>
                          e.dataset.titleId === window.torrentE2E.titleId).click();
                    """)
                else:
                    wait_for(lambda: exists('[data-title-id="tt90000001"]'), "filme sintético", 30)
                    click('[data-title-id="tt90000001"]')
                wait_for(lambda: execute("return window.torrentE2E.streams.length > 0"), "fontes", 60)
                execute("""
                    const quality = /(?:^|[^a-z0-9])(4320p?|2160p?|1440p?|1080p?|720p?|480p?|360p?|8k|4k|2k)(?![a-z0-9])/i;
                    const d = window.torrentE2E;
                    d.sources360 = Array.from(new Map(d.streams.filter(s => {
                      const match = String(s.filename || '').match(quality) || String(s.label || '').match(quality);
                      return match && /^360p?$/i.test(match[1]);
                    })
                      .map(s => [s.id, s])).values());
                    d.expectedSource = arguments[1] ? null : d.sources360[arguments[0]-1]?.id || null;
                """, args.source_index, args.automatic)
                count = execute("return window.torrentE2E.sources360.length")
                log(f"Fontes 360p disponíveis: {count}")
                if count == 0 or (not args.automatic and count < args.source_index):
                    raise RuntimeError("A fonte 360p solicitada não está disponível")
                wait_for(lambda: exists('#detail-dialog [data-action="play"]:enabled'), "ação Assistir")
                if count > 1 and not args.automatic:
                    # Choose the specific source through the manual version list.
                    click('#detail-dialog .versions summary')
                    execute("""
                        const d = window.torrentE2E;
                        const options = Array.from(document.querySelectorAll('#detail-dialog [data-action="version"]'));
                        const option = options.find(e => e.dataset.sourceId === d.expectedSource);
                        if (!option) throw Error('Fonte manual ausente');
                        option.click();
                    """)
                else:
                    wait_for(lambda: exists('#quality-select option[value="360"]'), "resolução 360p")
                    execute("""
                        const q = document.querySelector('#quality-select'); q.value = '360';
                        q.dispatchEvent(new Event('change', {bubbles:true}));
                        document.querySelector('#detail-dialog [data-action="play"]').click();
                    """)
                log("Preparação da fonte 360p iniciada")
                last = None
                last_attempt_count = 0
                deadline = time.monotonic() + (365 if args.ray_gunn and args.automatic else 205 if args.ray_gunn else 60)
                range_checked = False
                captured = False
                while time.monotonic() < deadline:
                    if args.ray_gunn:
                        downloads = temp / "data/downloads"
                        allocated = sum(f.stat().st_blocks * 512 for f in downloads.rglob("*")
                                        if f.is_file() and not f.is_symlink()) if downloads.exists() else 0
                        if allocated > 24 * 1024**2:
                            raise RuntimeError("Limite de 24 MiB em downloads alcançado")
                    data = execute("""
                        const d = window.torrentE2E, v = document.querySelector('#detail-dialog video');
                        const q = v && v.getVideoPlaybackQuality ? v.getVideoPlaybackQuality() : null;
                        const hint = document.querySelector('.player-audio-hint');
                        return {events:d.events, sessions:d.sessions, frame:d.firstFrame ||
                          !!(q && q.totalVideoFrames > 0), currentTime:v ? v.currentTime : 0,
                          readyState:v ? v.readyState : 0, videoError:v && v.error ? v.error.code : null,
                          muted:v ? v.muted : false, controls:v ? v.controls : false,
                          inline:v ? v.playsInline : false, autoplay:v ? v.autoplay : false,
                          hint:!!hint && !hint.hidden, overlay:!!document.querySelector('[data-action="resume"]'),
                          videoPresent:!!v, wrongSource:d.wrongSource,
                          attempts:d.attempts.length, uniqueAttempts:new Set(d.attempts).size,
                          only360:d.attempts.every(id => d.sources360.some(s => s.id === id)),
                          finalError:!!document.querySelector('.playback-preparation [role="alert"]')};
                    """)
                    event = data["events"][-1]["event"] if data["events"] else {}
                    discovery = {k: v for k, v in (event.get("discovery") or {}).items()
                                 if k in {"peers", "dhtRunning", "dhtNodes", "trackersAccepted",
                                          "trackerReplies", "trackerErrors", "trackerPeers",
                                          "seeds", "payloadBytes", "payloadRate"}}
                    summary = (event.get("path"), event.get("state"), event.get("phase"),
                               event.get("progress"), event.get("errorCode"), discovery or None)
                    if summary != last:
                        log("API " + json.dumps({k: v for k, v in zip(
                            ("route", "state", "phase", "progress", "errorCode", "discovery"), summary) if v is not None},
                            ensure_ascii=False))
                        last = summary
                    if data["wrongSource"]:
                        raise RuntimeError("A interface tentou uma fonte diferente da selecionada")
                    if args.automatic and (not data["only360"] or data["attempts"] != data["uniqueAttempts"]):
                        raise RuntimeError("A seleção automática repetiu a fonte ou saiu de 360p")
                    if args.automatic and data["attempts"] > last_attempt_count:
                        last_attempt_count = data["attempts"]
                        log(f"Seleção automática iniciou a fonte 360p {last_attempt_count}")
                    if args.screenshots and not captured and event.get("state") == "preparing" and not data["videoPresent"]:
                        status, shot = request(wd, base + "/screenshot")
                        if status == 200:
                            args.screenshots.mkdir(parents=True, exist_ok=True)
                            (args.screenshots / "preparacao-torrent.png").write_bytes(base64.b64decode(shot["value"]))
                            captured = True
                            log("Captura da preparação sintética salva")
                    if event.get("state") == "error" and (not args.automatic or data["finalError"]):
                        raise RuntimeError("A preparação da fonte falhou: " + str(event.get("errorCode") or "erro"))
                    if event.get("state") == "ready" and not range_checked and data["sessions"]:
                        status, headers, body = request(web, "/api/video/" + data["sessions"][-1],
                                                       headers={"Range": "bytes=0-63"}, raw=True, timeout=25)
                        log(f"Leitura HTTP {status}, {len(body)} bytes, Content-Range "
                            + ("presente" if headers.get("Content-Range") else "ausente"))
                        if status != 206 or len(body) != 64 or not headers.get("Content-Range"):
                            raise RuntimeError("A leitura parcial não foi confirmada")
                        range_checked = True
                    if data["frame"] and data["readyState"] >= 2 and data["currentTime"] > 0.2:
                        if not range_checked:
                            raise RuntimeError("O vídeo iniciou sem confirmação da leitura parcial")
                        if not data["controls"] or not data["inline"] or data["autoplay"] or data["overlay"]:
                            raise RuntimeError("Controles ou início do vídeo fora do esperado")
                        if data["muted"] != data["hint"]:
                            raise RuntimeError("Indicação de áudio inconsistente")
                        if args.screenshots:
                            status, shot = request(wd, base + "/screenshot")
                            if status == 200:
                                args.screenshots.mkdir(parents=True, exist_ok=True)
                                (args.screenshots / "reproducao-sintetica.png").write_bytes(
                                    base64.b64decode(shot["value"]))
                        log("PASSOU: primeiro quadro e relógio avançando, áudio " + ("mudo" if data["muted"] else "ativo"))
                        return 0
                    if data["videoError"]:
                        raise RuntimeError("Erro do decodificador: " + str(data["videoError"]))
                    time.sleep(0.6)
                raise RuntimeError("Tempo esgotado antes da reprodução")
        except Exception as error:
            log("FALHOU: " + str(error))
            return 1
        finally:
            if browser_session:
                try:
                    status, result = request(wd, "/session/" + browser_session + "/execute/sync", "POST",
                                             {"script": "return window.torrentE2E ? window.torrentE2E.sessions : []",
                                              "args": []})
                    for session in (result.get("value") or []) if status == 200 else []:
                        code, _ = request(web, "/api/stop", "POST", {"sessionId": session})
                        log(f"Encerramento da sessão HTTP {code}")
                    request(wd, "/session/" + browser_session, "DELETE", timeout=10)
                except (OSError, ValueError, KeyError):
                    pass
            stop(browser)
            stop(server)
            log("Processos isolados encerrados")


if __name__ == "__main__":
    sys.exit(main())
