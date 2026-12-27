#!/usr/bin/env python3
"""Exercita a interface em Firefox com catálogo e vídeo sintéticos locais."""

import base64
import json
import os
from pathlib import Path
import shutil
import socket
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.request


ROOT = Path(__file__).resolve().parents[1]
SERVER = ROOT / "web/server/build/install/popcorntime-web/bin/popcorntime-web"
OPENER = urllib.request.build_opener(urllib.request.ProxyHandler({}))
ELEMENT = "element-6066-11e4-a52e-4f735466cecf"


def available_port():
    with socket.socket() as sock:
        sock.bind(("127.0.0.1", 0))
        return sock.getsockname()[1]


def request(base, method, path, body=None, timeout=5):
    data = None if body is None else json.dumps(body).encode()
    req = urllib.request.Request(
        base + path, data=data, method=method, headers={"Content-Type": "application/json"}
    )
    try:
        with OPENER.open(req, timeout=timeout) as response:
            return json.load(response)
    except urllib.error.HTTPError as error:
        raise RuntimeError(error.read().decode(errors="replace")) from error


def wait_until(check, description, timeout=30):
    deadline = time.monotonic() + timeout
    last_error = None
    while time.monotonic() < deadline:
        try:
            result = check()
            if result:
                return result
        except (OSError, RuntimeError) as error:
            last_error = error
        time.sleep(0.25)
    raise RuntimeError(f"Tempo esgotado aguardando {description}. {last_error or ''}")


def terminate(process):
    if process is not None and process.poll() is None:
        process.terminate()
        try:
            process.wait(timeout=10)
        except subprocess.TimeoutExpired:
            process.kill()
            process.wait()


def main():
    driver = shutil.which("geckodriver")
    if not driver:
        sys.exit("Instale geckodriver e Firefox para executar este teste.")
    if not SERVER.is_file():
        sys.exit("Gere a distribuição com ./gradlew :web-server:installDist.")

    with tempfile.TemporaryDirectory(prefix="popcorntime-browser-") as directory:
        temp = Path(directory)
        subprocess.run(
            [sys.executable, str(ROOT / "web/tests/prepare_fixture.py"), str(temp / "fixtures")],
            check=True,
        )
        # A second local episode exercises selection and playback after returning from the player.
        catalog_path = temp / "fixtures/catalog.json"
        catalog = json.loads(catalog_path.read_text())
        # Keep the automatic choices within a 720p display on headless Firefox.
        # Additional 360p files exercise a fixed-resolution fallback.
        movie_streams = catalog["streams"]["movie:tt90000001"]["streams"]
        for source in movie_streams:
            title = source["title"]
            source["title"] = title.replace("1080p", "720p") if "1080p" in title else title.replace("720p", "360p")
        for index in (1, 2):
            filename = f"video-360-{index}.mp4"
            shutil.copyfile(temp / "fixtures/video.mp4", temp / "fixtures" / filename)
            movie_streams.append({"title": f"Teste 360p {index} MP4 H.264", "fixtureFile": filename,
                                  "seeds": 50 - index})
        series = catalog["details"]["series:tt90000002"]["meta"]
        if not any(video["id"] == "tt90000002:1:2" for video in series["videos"]):
            series["videos"].append({"id": "tt90000002:1:2", "season": 1, "episode": 2, "title": "Segundo episódio"})
            catalog["streams"]["series:tt90000002:1:2"] = catalog["streams"]["series:tt90000002:1:1"]
        catalog_path.write_text(json.dumps(catalog, ensure_ascii=False))
        web_port = available_port()
        driver_port = available_port()
        while driver_port == web_port:
            driver_port = available_port()
        web = f"http://127.0.0.1:{web_port}"
        webdriver = f"http://127.0.0.1:{driver_port}"
        env = os.environ.copy()
        env.update(
            WEB_HOST="127.0.0.1",
            WEB_PORT=str(web_port),
            WEB_DATA_DIR=str(temp / "data"),
            WEB_FIXTURES=str(temp / "fixtures/catalog.json"),
            WEB_ROOT=str(ROOT / "web/client"),
            PLAYBACK_SPEED_TEST="off",
        )
        server = browser = None
        session = None
        with (temp / "server.log").open("w+") as server_log, (temp / "driver.log").open("w+") as driver_log:
            try:
                server = subprocess.Popen([str(SERVER)], env=env, stdout=server_log, stderr=subprocess.STDOUT,
                                          start_new_session=True)
                wait_until(lambda: request(web, "GET", "/api/health").get("status") == "ok", "servidor")
                browser = subprocess.Popen(
                    [driver, "--port", str(driver_port)], stdout=driver_log, stderr=subprocess.STDOUT,
                    start_new_session=True
                )
                wait_until(lambda: request(webdriver, "GET", "/status")["value"]["ready"], "geckodriver")
                result = request(
                    webdriver,
                    "POST",
                    "/session",
                    {"capabilities": {"alwaysMatch": {
                        "browserName": "firefox",
                        "moz:firefoxOptions": {"args": ["-headless"]},
                    }}},
                    timeout=60,
                )
                session = result["value"]["sessionId"]
                base = f"/session/{session}"

                def execute(script, *args):
                    return request(webdriver, "POST", base + "/execute/sync", {
                        "script": script, "args": list(args)
                    })["value"]

                def element(selector):
                    return request(webdriver, "POST", base + "/element", {
                        "using": "css selector", "value": selector
                    })["value"][ELEMENT]

                def click(selector):
                    node = element(selector)
                    request(webdriver, "POST", base + f"/element/{node}/click", {})

                def screenshot(name):
                    target = os.environ.get("WEB_SMOKE_SCREENSHOTS")
                    if not target:
                        return
                    directory = Path(target)
                    directory.mkdir(parents=True, exist_ok=True)
                    image = request(webdriver, "GET", base + "/screenshot")["value"]
                    (directory / (name + ".png")).write_bytes(base64.b64decode(image))

                def exists(selector):
                    return execute("return !!document.querySelector(arguments[0])", selector)

                def select_value(selector, value):
                    execute("""
                        const select = document.querySelector(arguments[0]);
                        select.value = arguments[1];
                        if (select.value !== arguments[1]) throw new Error('Opção indisponível');
                        select.dispatchEvent(new Event('change', { bubbles: true }));
                    """, selector, value)

                def check_player_advances(name):
                    wait_until(
                        lambda: execute("""
                            const video = document.querySelector('#detail-dialog video');
                            return !!video && video.readyState >= 2 && video.currentTime > 0;
                        """),
                        f"início automático de {name}",
                    )
                    snapshot = execute("""
                        const video = document.querySelector('#detail-dialog video');
                        const hint = document.querySelector('.player-audio-hint');
                        const message = document.querySelector('.player-message');
                        const bounds = video.getBoundingClientRect();
                        return {time: video.currentTime, muted: video.muted, controls: video.controls,
                            inline: video.playsInline, autoplay: video.autoplay,
                            hint: !!hint && !hint.hidden, message: !!message && !message.hidden,
                            hintBelow: !hint || hint.hidden || hint.getBoundingClientRect().top >= bounds.bottom - 1,
                            overlay: !!document.querySelector('#detail-dialog [data-action="resume"]')};
                    """)
                    if not (snapshot["controls"] and snapshot["inline"] and not snapshot["autoplay"]
                            and not snapshot["overlay"] and not snapshot["message"]
                            and snapshot["hint"] == snapshot["muted"] and snapshot["hintBelow"]):
                        raise AssertionError(f"Controles ou estado de áudio incorretos: {snapshot}")
                    wait_until(
                        lambda: execute("""
                            const video = document.querySelector('#detail-dialog video');
                            return !!video && video.currentTime > arguments[0] + 0.15;
                        """, snapshot["time"]),
                        f"avanço do vídeo de {name} sem novo clique",
                    )

                def play_from_details(name, check_pending_player=False):
                    page = "#detail-dialog.title-page[open]"
                    play = page + ' [data-action="play"]:enabled'
                    wait_until(lambda: exists(play), f"botão Assistir de {name}")
                    layout = execute("""
                        const panel = document.querySelector(arguments[0]);
                        const bounds = panel.getBoundingClientRect();
                        const action = panel.querySelector('[data-action="play"]');
                        const button = action.getBoundingClientRect();
                        return {
                            title: panel.querySelector('#dialog-title')?.textContent,
                            action: action.textContent,
                            width: innerWidth, height: innerHeight,
                            left: bounds.left, top: bounds.top,
                            right: bounds.right, bottom: bounds.bottom,
                            overflow: panel.scrollWidth - panel.clientWidth,
                            visible: button.width > 0 && button.height > 0 &&
                                button.left >= 0 && button.right <= innerWidth &&
                                button.top >= 0 && button.bottom <= innerHeight,
                        };
                    """, page)
                    if not (
                        layout["title"] == name and "Assistir" in layout["action"]
                        and (not check_pending_player or layout["width"] <= 560) and layout["visible"]
                        and abs(layout["left"]) <= 1 and abs(layout["top"]) <= 1
                        and abs(layout["right"] - layout["width"]) <= 1
                        and abs(layout["bottom"] - layout["height"]) <= 1
                        and layout["overflow"] <= 1
                    ):
                        raise AssertionError(f"Detalhes fora da tela ou ação indisponível: {layout}")
                    if check_pending_player:
                        # Keep the POST pending and move the monotonic UI clock across
                        # the 5 s and 30 s thresholds without delaying the test.
                        execute("""
                            const original = window.fetch.bind(window);
                            const originalNow = performance.now.bind(performance);
                            window.testClockOffset = 0;
                            Object.defineProperty(performance, 'now', {
                                configurable: true, value: () => originalNow() + window.testClockOffset
                            });
                            window.playStops = [];
                            window.fetch = async (...args) => {
                                const path = new URL(args[0], location.href).pathname;
                                if (path === '/api/play') {
                                    window.heldAttempt = JSON.parse(args[1].body).attemptId;
                                    await new Promise(resolve => { window.releasePlayRequest = resolve; });
                                }
                                if (path === '/api/stop') window.playStops.push(JSON.parse(args[1].body));
                                return original(...args);
                            };
                            window.restorePendingTest = () => {
                                window.fetch = original;
                                delete performance.now;
                                delete window.testClockOffset;
                            };
                        """)
                    click(play)
                    if check_pending_player:
                        wait_until(
                            lambda: execute("return !!window.releasePlayRequest && !!document.querySelector('.playback-preparation')"),
                            "preparação antes da resposta de reprodução",
                        )
                        layout = execute("""
                            const panel = document.querySelector('#detail-dialog');
                            const bounds = panel.getBoundingClientRect();
                            return {
                                width: innerWidth, height: innerHeight,
                                left: bounds.left, top: bounds.top, right: bounds.right, bottom: bounds.bottom,
                                video: !!panel.querySelector('video'),
                                status: panel.querySelector('.preparation-status')?.textContent,
                                title: panel.querySelector('#dialog-title')?.textContent,
                                cancel: !panel.querySelector('[data-action="cancel"]').hidden,
                                focus: document.activeElement?.id,
                            };
                        """)
                        if not (
                            layout["width"] <= 560 and abs(layout["left"]) <= 1 and abs(layout["top"]) <= 1
                            and abs(layout["right"] - layout["width"]) <= 1
                            and abs(layout["bottom"] - layout["height"]) <= 1
                            and not layout["video"] and layout["cancel"] and layout["title"] == name
                            and layout["focus"] == "dialog-title"
                        ):
                            raise AssertionError(f"Preparação fora do esperado: {layout}")
                        execute("window.testClockOffset = 6000;")
                        wait_until(lambda: exists('.preparation-explanation:not([hidden])'), "explicação de espera")
                        execute("window.testClockOffset = 31000;")
                        wait_until(lambda: exists('[data-action="retry"]:not([hidden])'), "ações após 30 segundos")
                        if not exists('[data-action="back-options"]:not([hidden])'):
                            raise AssertionError("Voltar às opções não foi oferecido.")
                        attempt = execute("return window.heldAttempt")
                        click('[data-action="cancel"]')
                        wait_until(lambda: exists('#detail-dialog[open][data-kind="details"]'), "retorno após cancelar POST")
                        wait_until(lambda: execute("return window.playStops.some(s => s.attemptId === arguments[0])", attempt),
                                   "parada da tentativa pendente")
                        execute("window.releasePlayRequest(); window.restorePendingTest();")
                        # A late response cannot open a player. Start again with a controlled
                        # buffering snapshot, then allow the real local session to proceed.
                        execute("""
                            const original = window.fetch.bind(window);
                            let reported = false;
                            window.fetch = async (...args) => {
                                const path = new URL(args[0], location.href).pathname;
                                if (path === '/api/session') {
                                    if (!reported) {
                                        reported = true;
                                        return new Response(JSON.stringify({
                                            state: 'preparing', phase: 'buffering', progress: 0.42
                                        }), { status: 200, headers: { 'Content-Type': 'application/json' } });
                                    }
                                    await new Promise(resolve => { window.releaseSessionRequest = resolve; });
                                    window.fetch = original;
                                }
                                return original(...args);
                            };
                        """)
                        click(play)
                        wait_until(lambda: exists('.playback-preparation .player-loading[aria-valuenow="42"]'),
                                   "reserva inicial medida")
                        if exists('#detail-dialog video'):
                            raise AssertionError("O vídeo foi montado antes de ready.")
                        wait_until(lambda: execute("return !!window.releaseSessionRequest"), "consulta retida")
                        execute("window.releaseSessionRequest(); delete window.releaseSessionRequest;")
                    check_player_advances(name)

                def check_cancelled_preload():
                    # A pending status request must be aborted and its torrent session stopped.
                    execute("""
                        const original = window.fetch.bind(window);
                        window.restoreTestFetch = () => { window.fetch = original; };
                        window.fetch = async (...args) => {
                            const url = new URL(args[0], location.href);
                            if (url.pathname === '/api/session') {
                                window.cancelledSession = url.searchParams.get('sessionId');
                                return new Promise((resolve, reject) => {
                                    const signal = args[1].signal;
                                    const abort = () => {
                                        window.cancelledPoll = true;
                                        reject(new DOMException('Aborted', 'AbortError'));
                                    };
                                    if (signal.aborted) abort();
                                    else signal.addEventListener('abort', abort, { once: true });
                                });
                            }
                            const response = await original(...args);
                            if (url.pathname === '/api/stop') window.cancelStopStatus = response.status;
                            return response;
                        };
                    """)
                    click('#detail-dialog [data-action="play"]:enabled')
                    wait_until(lambda: execute("return !!window.cancelledSession"), "sessão em preparação")
                    session_id = execute("return window.cancelledSession")
                    click('#detail-dialog [data-action="close"]')
                    wait_until(lambda: exists('#detail-dialog[open][data-kind="details"]'), "retorno aos detalhes")
                    wait_until(lambda: execute("return window.cancelStopStatus === 200 && !!window.cancelledPoll"),
                               "cancelamento do pré-carregamento")
                    execute("window.restoreTestFetch(); delete window.restoreTestFetch;")
                    try:
                        OPENER.open(web + "/api/session?sessionId=" + session_id, timeout=5).close()
                        raise AssertionError("A sessão cancelada continua ativa.")
                    except urllib.error.HTTPError as error:
                        if error.code != 404:
                            raise

                def check_format_fallback(manual=False):
                    # Simulate a decoder failure before playback starts. Automatic
                    # selection may retry another source, manual selection may not.
                    execute("""
                        const original = window.fetch.bind(window);
                        window.playAttempts = [];
                        const observer = new MutationObserver(records => {
                            for (const record of records) {
                                const video = record.target;
                                if (video.tagName !== 'VIDEO' || !video.getAttribute('src')) continue;
                                observer.disconnect();
                                Object.defineProperty(video, 'error', { value: { code: 4 }, configurable: true });
                                video.dispatchEvent(new Event('error'));
                                break;
                            }
                        });
                        observer.observe(document.querySelector('#detail-dialog'), {
                            attributes: true, subtree: true, attributeFilter: ['src']
                        });
                        window.fetch = (...args) => {
                            if (new URL(args[0], location.href).pathname === '/api/play') {
                                window.playAttempts.push(JSON.parse(args[1].body).sourceId);
                            }
                            return original(...args);
                        };
                        window.restoreFormatTest = () => { observer.disconnect(); window.fetch = original; };
                    """)
                    if manual:
                        click('#detail-dialog .versions summary')
                        wait_until(lambda: exists('#detail-dialog [data-action="version"]'), "versões expandidas")
                        click('#detail-dialog [data-action="version"]')
                        wait_until(lambda: exists('#detail-dialog .playback-preparation [role="alert"]'), "erro de versão manual")
                        if execute("return window.playAttempts.length") != 1:
                            raise AssertionError("A versão manual foi trocada automaticamente.")
                    else:
                        click('#detail-dialog [data-action="play"]:enabled')
                        wait_until(lambda: execute("""
                            const video = document.querySelector('#detail-dialog video');
                            return window.playAttempts.length === 2 && !!video && video.currentTime > 0;
                        """), "reprodução pela alternativa compatível")
                        attempts = execute("return window.playAttempts;")
                        if attempts[0] == attempts[1]:
                            raise AssertionError("A alternativa repetiu a mesma fonte.")
                    execute("window.restoreFormatTest(); delete window.restoreFormatTest;")
                    click('#detail-dialog [data-action="close"]')
                    wait_until(lambda: exists('#detail-dialog[open][data-kind="details"]'), "retorno após tentativa")

                def check_autoplay_gesture():
                    # Exercise both browser policies while retaining the real video element.
                    execute("""
                        const proto = HTMLMediaElement.prototype;
                        const play = proto.play;
                        window.autoplayTest = { mode: 'blocked', calls: [] };
                        proto.play = function() {
                            const test = window.autoplayTest;
                            test.calls.push({ muted: this.muted, src: this.getAttribute('src') });
                            if (test.mode === 'blocked' || (test.mode === 'muted-only' && !this.muted))
                                return Promise.reject(new DOMException('Gesture required', 'NotAllowedError'));
                            return play.call(this);
                        };
                        window.restoreAutoplay = () => {
                            proto.play = play;
                            delete window.autoplayTest;
                        };
                    """)
                    click('#detail-dialog [data-action="play"]:enabled')
                    wait_until(lambda: exists('#detail-dialog .player-message:not([hidden])'), "bloqueio das duas tentativas")
                    blocked = execute("""
                        const video = document.querySelector('#detail-dialog video');
                        const box = document.querySelector('.player-message');
                        const loading = document.querySelector('.player-loading');
                        return {calls: window.autoplayTest.calls, paused: video.paused, inline: video.playsInline,
                            controls: video.controls, autoplay: video.autoplay, loading: !loading.hidden,
                            overlay: !!box.querySelector('button') || !!document.querySelector('[data-action="resume"]'),
                            below: box.getBoundingClientRect().top >= video.getBoundingClientRect().bottom - 1};
                    """)
                    if not (len(blocked["calls"]) == 2 and [c["muted"] for c in blocked["calls"]] == [False, True]
                            and blocked["calls"][0]["src"] == blocked["calls"][1]["src"]
                            and blocked["paused"] and blocked["inline"] and blocked["controls"]
                            and not blocked["autoplay"] and not blocked["loading"] and not blocked["overlay"]
                            and blocked["below"]):
                        raise AssertionError(f"Bloqueio de autoplay fora do esperado: {blocked}")
                    # Keyboard input to the focused native video control supplies the gesture.
                    execute("document.querySelector('#detail-dialog video').focus();")
                    video = element('#detail-dialog video')
                    request(webdriver, "POST", base + f"/element/{video}/value", {"text": " "})
                    wait_until(lambda: execute("""
                        const v = document.querySelector('#detail-dialog video');
                        return !!v && v.readyState >= 2 && v.currentTime > 0;
                    """), "reprodução pelo controle nativo")
                    if execute("return window.autoplayTest.calls.length") != 2:
                        raise AssertionError("A aplicação repetiu autoplay após o gesto nativo.")
                    execute("document.querySelector('#detail-dialog video').pause();")
                    wait_until(lambda: execute("return document.querySelector('#detail-dialog video').paused"), "pausa")
                    execute("document.querySelector('#detail-dialog video').focus();")
                    video = element('#detail-dialog video')
                    request(webdriver, "POST", base + f"/element/{video}/value", {"text": " "})
                    wait_until(lambda: execute("""
                        const v = document.querySelector('#detail-dialog video');
                        return !v.paused && v.currentTime > 0;
                    """), "retomada")
                    click('#detail-dialog [data-action="close"]')
                    wait_until(lambda: exists('#detail-dialog[open][data-kind="details"]'), "retorno após gesto")
                    execute("window.autoplayTest.mode = 'muted-only'; window.autoplayTest.calls = [];")
                    play_from_details("Filme de Teste")
                    muted = execute("""
                        const video = document.querySelector('#detail-dialog video');
                        const hint = document.querySelector('.player-audio-hint');
                        return { muted: video.muted, calls: window.autoplayTest.calls,
                            hint: !!hint && !hint.hidden,
                            below: !!hint && hint.getBoundingClientRect().top >= video.getBoundingClientRect().bottom - 1 };
                    """)
                    if not (muted["muted"] and muted["hint"] and muted["below"]
                            and [c["muted"] for c in muted["calls"]] == [False, True]):
                        raise AssertionError(f"Fallback mudo fora do esperado: {muted}")
                    execute("window.restoreAutoplay(); delete window.restoreAutoplay;")
                    click('#detail-dialog [data-action="close"]')
                    wait_until(lambda: exists('#detail-dialog[open][data-kind="details"]'), "retorno após autoplay mudo")

                def check_360_fallback():
                    # Restrict the list to the two real 360p fixture sources.
                    # Only the first session is synthetic, and no media is requested for it.
                    wait_until(lambda: not exists('#detail-dialog[open]'), "fechamento dos detalhes")
                    execute("""
                        const original = window.fetch.bind(window);
                        window.playAttempts = [];
                        window.fetch = async (...args) => {
                            const url = new URL(args[0], location.href);
                            if (url.pathname === '/api/streams') {
                                const response = await original(...args);
                                const body = await response.json();
                                const streams = body.streams.filter(s => /Teste 360p/i.test(s.label));
                                return new Response(JSON.stringify({ streams }), {
                                    status: 200, headers: { 'Content-Type': 'application/json' }
                                });
                            }
                            if (url.pathname === '/api/play') {
                                window.playAttempts.push(JSON.parse(args[1].body).sourceId);
                                if (window.playAttempts.length === 1) return new Response(JSON.stringify({
                                    sessionId: 'ui-test', url: '/video/ui-test'
                                }), { status: 200, headers: { 'Content-Type': 'application/json' } });
                            }
                            if (url.pathname === '/api/session' && url.searchParams.get('sessionId') === 'ui-test') {
                                return new Response(JSON.stringify({ state: 'error', errorCode: 'metadata_timeout' }),
                                    { status: 200, headers: { 'Content-Type': 'application/json' } });
                            }
                            if (url.pathname === '/api/stop' && JSON.parse(args[1].body).sessionId === 'ui-test') {
                                return new Response('{}', { status: 200 });
                            }
                            return original(...args);
                        };
                        window.restore360 = () => { window.fetch = original; };
                    """)
                    click('[data-title-id="tt90000001"]')
                    wait_until(lambda: exists('#quality-select option[value="360"]'), "opções 360p")
                    select_value('#quality-select', '360')
                    click('#detail-dialog [data-action="play"]:enabled')
                    wait_until(lambda: execute("""
                        const v = document.querySelector('#detail-dialog video');
                        return window.playAttempts.length === 2 && !!v && v.currentTime > 0;
                    """), "alternativa 360p")
                    if not execute("return window.playAttempts[0] !== window.playAttempts[1]"):
                        raise AssertionError("A alternativa repetiu a mesma fonte.")
                    click('#detail-dialog [data-action="close"]')
                    wait_until(lambda: exists('#detail-dialog[open][data-kind="details"]'), "retorno 360p")
                    wait_until(lambda: execute("return document.querySelector('#quality-select')?.value === '360'"),
                               "resolução preservada")
                    execute("window.restore360(); delete window.restore360;")
                    click('#detail-dialog [data-action="close"]')
                    wait_until(lambda: not exists('#detail-dialog[open]'), "fechamento após alternativa")

                request(webdriver, "POST", base + "/window/rect", {"width": 390, "height": 900})
                request(webdriver, "POST", base + "/url", {"url": web})
                wait_until(lambda: exists('[data-title-id="tt90000001"]'), "cartão do filme")
                wait_until(lambda: execute("return !document.querySelector('#adaptive-local').textContent.includes('Medindo')"),
                           "medição local")
                if not execute("return document.documentElement.scrollWidth <= innerWidth"):
                    raise AssertionError("A página inicial tem rolagem horizontal.")
                # Firefox's outer window has a minimum width. An iframe exercises
                # the actual CSS viewport at 320, 390 and 500 pixels.
                for width in (320, 390, 500):
                    execute("""
                        const frame = document.createElement('iframe');
                        frame.id = 'adaptive-layout-test';
                        frame.style.cssText = 'position:fixed;left:0;top:0;border:0;visibility:hidden;width:' +
                            arguments[0] + 'px;height:800px';
                        frame.srcdoc = '<!doctype html><link rel="stylesheet" href="/styles.css"><main class="content">' +
                            document.querySelector('#adaptive-card').outerHTML + '</main>';
                        document.body.append(frame);
                    """, width)
                    wait_until(lambda: execute("""
                        const frame = document.querySelector('#adaptive-layout-test');
                        return frame.contentDocument?.readyState === 'complete' &&
                            !!frame.contentDocument.querySelector('.adaptive-metrics');
                    """), f"layout de {width}px")
                    layout = execute("""
                        const frame = document.querySelector('#adaptive-layout-test');
                        const doc = frame.contentDocument;
                        const grid = doc.querySelector('.adaptive-metrics');
                        return {width: doc.documentElement.clientWidth, scroll: doc.documentElement.scrollWidth,
                            columns: frame.contentWindow.getComputedStyle(grid).gridTemplateColumns.split(' ').length};
                    """)
                    if layout["width"] != width or layout["scroll"] > width or layout["columns"] != (1 if width == 320 else 2):
                        raise AssertionError(f"Cartão adaptativo em {width}px incorreto: {layout}")
                    execute("document.querySelector('#adaptive-layout-test').remove()")
                screenshot("inicio")
                click("#adaptive-change")
                wait_until(lambda: exists("#adaptive-dialog[open]"), "seletor de resolução")
                screenshot("alterar")
                click('#adaptive-dialog [data-action="profile-height"]')
                wait_until(lambda: execute("return document.activeElement.id === 'adaptive-change'"), "foco no seletor")
                # Use a known device limit to exercise the warning independently of
                # the screen size and network exposed by the test browser.
                execute("""
                    const original = window.fetch.bind(window);
                    window.fetch = (...args) => {
                        if (new URL(args[0], location.href).pathname === '/api/adaptive') {
                            const body = JSON.parse(args[1].body);
                            Object.assign(body.profile, { screenHeight: 480, bandwidthKbps: 1000000,
                                ramMb: 8192, freeBytes: 10737418240, supportedCodecs: null, decodeLimits: null });
                            args[1] = { ...args[1], body: JSON.stringify(body) };
                        }
                        return original(...args);
                    };
                    window.restoreAdaptiveLimit = () => { window.fetch = original; };
                """)
                click('[data-title-id="tt90000001"]')
                wait_until(lambda: exists("#detail-dialog .quality-info"), "explicação de resolução")
                wait_until(lambda: exists('#quality-select option[value="720"]'), "resoluções do filme")
                if exists('#detail-dialog .quality-info.warning'):
                    raise AssertionError("O automático exibiu um aviso de resolução.")
                select_value('#quality-select', '720')
                wait_until(lambda: exists('#detail-dialog .quality-info.warning'), "aviso da resolução manual")
                if exists('#detail-dialog [data-selection-risk]'):
                    raise AssertionError("O aviso apareceu fora do diálogo.")
                click('#detail-dialog .quality-info')
                wait_until(lambda: exists('#adaptive-dialog[open]'), "explicação do aviso")
                warning_copy = execute("return document.querySelector('#adaptive-dialog .adaptive-dialog-copy')?.textContent")
                if not warning_copy or '480p' not in warning_copy:
                    raise AssertionError(f"O aviso não explicou o limite estimado: {warning_copy}")
                click('#adaptive-dialog [data-action="close-explanation"]')
                wait_until(lambda: execute("return document.activeElement.classList.contains('quality-info')"),
                           "foco após aviso")
                select_value('#quality-select', '')
                wait_until(lambda: not exists('#detail-dialog .quality-info.warning'), "retorno ao automático")
                execute("window.restoreAdaptiveLimit(); delete window.restoreAdaptiveLimit;")
                select_value('#quality-select', '360')
                select_value('#quality-select', '')
                click("#detail-dialog .quality-info")
                wait_until(lambda: exists("#adaptive-dialog[open]"), "janela de explicação")
                wait_until(lambda: execute("""
                    const copy = document.querySelector('#adaptive-dialog .adaptive-dialog-copy');
                    return !!copy && !copy.textContent.includes('ainda estão sendo avaliadas');
                """), "justificativa da resolução")
                screenshot("explicacao")
                click('#adaptive-dialog [data-action="close-explanation"]')
                wait_until(lambda: execute("return document.activeElement.classList.contains('quality-info')"), "foco nos detalhes")
                screenshot("filme")
                play_from_details("Filme de Teste", check_pending_player=True)
                click('#detail-dialog [data-action="close"]')
                wait_until(lambda: exists('#detail-dialog[open][data-kind="details"]'), "volta aos detalhes")
                check_cancelled_preload()
                check_format_fallback()
                wait_until(lambda: exists('#detail-dialog .versions:not([hidden]) summary'), "versões disponíveis")
                check_format_fallback(manual=True)
                check_autoplay_gesture()
                wait_until(lambda: exists('#preferred-audio'), "preferência de áudio")
                select_value('#preferred-audio', 'pt-PT')
                request(webdriver, "POST", base + "/refresh", {})
                wait_until(lambda: execute("return document.readyState === 'complete'"), "recarga")
                if not exists('#preferred-audio'):
                    wait_until(lambda: exists('[data-title-id="tt90000001"]'), "filme após recarga")
                    click('[data-title-id="tt90000001"]')
                wait_until(lambda: execute("return document.querySelector('#preferred-audio')?.value === 'pt-PT'"),
                           "preferência de áudio persistida")
                wait_until(lambda: exists('#quality-select:enabled'), "resoluções disponíveis")
                qualities = execute("""
                    const select = document.querySelector('#quality-select');
                    if (select.getAttribute('aria-label') !== 'Resolução do vídeo' ||
                        select.closest('label').querySelector('span').textContent !== 'Resolução') {
                        throw new Error('Rótulo de resolução incorreto');
                    }
                    return [select.value, ...Array.from(select.options, opt => opt.text)];
                """)
                if not (len(qualities) == 4 and qualities[0] == "" and qualities[1].startswith("Automática")
                        and qualities[2:] == ["720p", "360p"]):
                    raise AssertionError(f"Resolução padrão ou opções incorretas: {qualities}")
                select_value('#quality-select', '720')
                play_from_details("Filme de Teste")
                click('#detail-dialog [data-action="close"]')
                wait_until(lambda: exists('#detail-dialog [data-action="favorite"]'), "volta aos detalhes")
                click('#detail-dialog [data-action="favorite"]')
                click('#detail-dialog [data-action="close"]')
                wait_until(lambda: not exists("#detail-dialog[open]"), "fechamento dos detalhes")
                check_360_fallback()
                click('nav [data-view="lista"]')
                wait_until(lambda: exists('[data-title-id="tt90000001"]'), "lista salva")
                search = element("#search-input")
                request(webdriver, "POST", base + f"/element/{search}/value", {"text": "Série"})
                wait_until(lambda: exists('[data-title-id="tt90000002"]'), "busca de série")
                click('[data-title-id="tt90000002"]')
                wait_until(lambda: exists("#season-select option:checked"), "temporada selecionada")
                wait_until(lambda: exists("#episode-select option:checked"), "episódio selecionado")
                request(webdriver, "POST", base + "/window/rect", {"width": 1100, "height": 800})
                play_from_details("Série de Teste")
                click('#detail-dialog [data-action="close"]')
                wait_until(lambda: exists('#detail-dialog[open][data-kind="details"]'), "retorno aos episódios")
                wait_until(lambda: exists('#episode-select option[value="tt90000002:1:2"]'), "segundo episódio")
                select_value('#episode-select', 'tt90000002:1:2')
                play_from_details("Série de Teste")
                if not execute("""
                    const video = document.querySelector('#detail-dialog video');
                    return video.getAttribute('aria-label').includes('T1 E2');
                """):
                    raise AssertionError("O episódio selecionado não foi reproduzido.")
                click('#detail-dialog [data-action="close"]')
                wait_until(lambda: exists('#detail-dialog[open][data-kind="details"]'), "retorno aos detalhes")
                click('#detail-dialog [data-action="close"]')
                wait_until(lambda: not exists('#detail-dialog[open]'), "fechamento dos detalhes")
                click('[data-view="configuracoes"]')
                wait_until(lambda: exists('#adaptive-retest'), "configurações de reprodução")
                screenshot("configuracoes")
                click('.measurement-toggle input')
                wait_until(lambda: exists('#adaptive-retest:disabled'), "teste de conexão desativado")
                click('.measurement-toggle input')
                print("OK: Firefox validou autoplay, áudio persistido, gesto nativo, pausa, fallback e troca de episódio.")
            except Exception:
                server_log.flush()
                server_log.seek(0)
                driver_log.flush()
                driver_log.seek(0)
                print("Servidor:\n" + server_log.read()[-3000:], file=sys.stderr)
                print("Geckodriver:\n" + driver_log.read()[-3000:], file=sys.stderr)
                raise
            finally:
                if session:
                    try:
                        request(webdriver, "DELETE", f"/session/{session}")
                    except (OSError, RuntimeError):
                        pass
                terminate(browser)
                terminate(server)


if __name__ == "__main__":
    main()
