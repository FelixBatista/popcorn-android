#!/usr/bin/env python3
"""Exercita a interface em Firefox com catálogo e vídeo sintéticos locais."""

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
        )
        server = browser = None
        session = None
        with (temp / "server.log").open("w+") as server_log, (temp / "driver.log").open("w+") as driver_log:
            try:
                server = subprocess.Popen([str(SERVER)], env=env, stdout=server_log, stderr=subprocess.STDOUT)
                wait_until(lambda: request(web, "GET", "/api/health").get("status") == "ok", "servidor")
                browser = subprocess.Popen(
                    [driver, "--port", str(driver_port)], stdout=driver_log, stderr=subprocess.STDOUT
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

                def exists(selector):
                    return execute("return !!document.querySelector(arguments[0])", selector)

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
                        and layout["width"] <= 560 and layout["visible"]
                        and abs(layout["left"]) <= 1 and abs(layout["top"]) <= 1
                        and abs(layout["right"] - layout["width"]) <= 1
                        and abs(layout["bottom"] - layout["height"]) <= 1
                        and layout["overflow"] <= 1
                    ):
                        raise AssertionError(f"Detalhes fora da tela ou ação indisponível: {layout}")
                    if check_pending_player:
                        # Hold the play request and then report a partial buffer before readiness.
                        execute("""
                            const original = window.fetch.bind(window);
                            const sessionGate = new Promise(resolve => { window.releaseSessionRequest = resolve; });
                            let reportedProgress = false;
                            window.fetch = async (...args) => {
                                const path = new URL(args[0], location.href).pathname;
                                if (path === '/api/play') {
                                    await new Promise(resolve => { window.releasePlayRequest = resolve; });
                                } else if (path === '/api/session') {
                                    if (!reportedProgress) {
                                        reportedProgress = true;
                                        return new Response(JSON.stringify({ state: 'preparing', progress: 0.42 }),
                                            { status: 200, headers: { 'Content-Type': 'application/json' } });
                                    }
                                    await sessionGate;
                                    window.fetch = original;
                                }
                                return original(...args);
                            };
                        """)
                    click(play)
                    if check_pending_player:
                        wait_until(
                            lambda: execute("return !!window.releasePlayRequest && !!document.querySelector('#detail-dialog video')"),
                            "player antes de a sessão ficar pronta",
                        )
                        layout = execute("""
                            const panel = document.querySelector('#detail-dialog');
                            const video = panel.querySelector('video');
                            const bounds = video.getBoundingClientRect();
                            const dialog = panel.getBoundingClientRect();
                            return {
                                width: innerWidth, height: innerHeight,
                                left: bounds.left, top: bounds.top, right: bounds.right, bottom: bounds.bottom,
                                dialogLeft: dialog.left, dialogTop: dialog.top,
                                controls: video.controls,
                                loading: !panel.querySelector('.player-loading').hidden,
                                text: panel.innerText,
                                buttons: Array.from(panel.querySelectorAll('button')).map(b => b.dataset.action),
                            };
                        """)
                        if not (
                            layout["controls"] and layout["loading"] and abs(layout["left"]) <= 1 and abs(layout["top"]) <= 1
                            and abs(layout["right"] - layout["width"]) <= 1
                            and abs(layout["bottom"] - layout["height"]) <= 1
                            and abs(layout["dialogLeft"]) <= 1 and abs(layout["dialogTop"]) <= 1
                            and not layout["text"].strip() and layout["buttons"] == ["close"]
                        ):
                            raise AssertionError(f"Player contém conteúdo ou margens indevidas: {layout}")
                        execute("window.releasePlayRequest(); delete window.releasePlayRequest;")
                        wait_until(
                            lambda: exists('#detail-dialog .player-loading[aria-valuenow="42"]:not([hidden])'),
                            "progresso do pré-carregamento",
                        )
                        if not execute("return !document.querySelector('#detail-dialog video').hasAttribute('src')"):
                            raise AssertionError("O vídeo foi conectado antes de a sessão ficar pronta.")
                        execute("window.releaseSessionRequest(); delete window.releaseSessionRequest;")
                    wait_until(
                        lambda: execute("""
                            const video = document.querySelector('#detail-dialog video');
                            return !!video && video.readyState >= 2 && video.currentTime > 0;
                        """),
                        f"reprodução direta de {name}",
                    )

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
                    # selection may retry at the same resolution, manual selection may not.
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
                        click('#detail-dialog [data-action="version"]')
                        wait_until(lambda: exists('#detail-dialog .player-message:not([hidden])'), "erro de versão manual")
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

                request(webdriver, "POST", base + "/window/rect", {"width": 390, "height": 900})
                request(webdriver, "POST", base + "/url", {"url": web})
                wait_until(lambda: exists('[data-title-id="tt90000001"]'), "cartão do filme")
                click('[data-title-id="tt90000001"]')
                play_from_details("Filme de Teste", check_pending_player=True)
                click('#detail-dialog [data-action="close"]')
                wait_until(lambda: exists('#detail-dialog[open][data-kind="details"]'), "volta aos detalhes")
                check_cancelled_preload()
                check_format_fallback()
                wait_until(lambda: exists('#detail-dialog [data-action="version"]'), "versões disponíveis")
                check_format_fallback(manual=True)
                wait_until(lambda: exists('#quality-select:enabled'), "resoluções disponíveis")
                qualities = execute("""
                    const select = document.querySelector('#quality-select');
                    if (select.getAttribute('aria-label') !== 'Resolução do vídeo' ||
                        select.closest('label').querySelector('span').textContent !== 'Resolução') {
                        throw new Error('Rótulo de resolução incorreto');
                    }
                    return [select.value, ...Array.from(select.options, opt => opt.text)];
                """)
                if qualities != ["", "Automática", "1080p", "720p"]:
                    raise AssertionError(f"Resolução padrão ou opções incorretas: {qualities}")
                click('#quality-select option[value="1080"]')
                play_from_details("Filme de Teste")
                click('#detail-dialog [data-action="close"]')
                wait_until(lambda: exists('#detail-dialog [data-action="favorite"]'), "volta aos detalhes")
                click('#detail-dialog [data-action="favorite"]')
                click('#detail-dialog [data-action="close"]')
                wait_until(lambda: not exists("#detail-dialog[open]"), "fechamento dos detalhes")
                click('nav [data-view="lista"]')
                wait_until(lambda: exists('[data-title-id="tt90000001"]'), "lista salva")
                search = element("#search-input")
                request(webdriver, "POST", base + f"/element/{search}/value", {"text": "Série"})
                wait_until(lambda: exists('[data-title-id="tt90000002"]'), "busca de série")
                click('[data-title-id="tt90000002"]')
                wait_until(lambda: exists("#season-select option:checked"), "temporada selecionada")
                wait_until(lambda: exists("#episode-select option:checked"), "episódio selecionado")
                play_from_details("Série de Teste")
                print("OK: Firefox validou tela cheia mobile, reprodução direta, lista, busca e episódios.")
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
