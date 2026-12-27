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

                def play_from_details(name):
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
                    click(play)
                    wait_until(
                        lambda: execute("""
                            const video = document.querySelector('#detail-dialog video');
                            return !!video && video.readyState >= 2 && video.currentTime > 0;
                        """),
                        f"reprodução direta de {name}",
                    )

                request(webdriver, "POST", base + "/window/rect", {"width": 390, "height": 900})
                request(webdriver, "POST", base + "/url", {"url": web})
                wait_until(lambda: exists('[data-title-id="tt90000001"]'), "cartão do filme")
                click('[data-title-id="tt90000001"]')
                play_from_details("Filme de Teste")
                click('#detail-dialog [data-action="close"]')
                wait_until(lambda: not exists("#detail-dialog[open]"), "fechamento do player")
                click('[data-title-id="tt90000001"]')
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
                click('#detail-dialog [data-action="back"]')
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
