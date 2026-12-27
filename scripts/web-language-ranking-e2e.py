#!/usr/bin/env python3
"""Valida prioridade de seeders, desempate por idioma e autoplay em Firefox."""
import argparse
import base64
import importlib.util
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile

ROOT = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location("smoke", ROOT / "scripts/web-browser-smoke.py")
smoke = importlib.util.module_from_spec(spec)
spec.loader.exec_module(smoke)


def prepare(directory):
    catalog_path = directory / "catalog.json"
    subprocess.run([sys.executable, str(ROOT / "web/tests/prepare_fixture.py"), str(directory)],
                   check=True, stdout=subprocess.DEVNULL)
    catalog = json.loads(catalog_path.read_text())
    first = catalog["catalog"]["movie"]["metas"][0]
    first["originalLanguage"] = "ja"
    catalog["details"]["movie:tt90000001"]["meta"]["originalLanguage"] = "ja"
    second = {"id": "tt90000003", "type": "movie", "name": "Filme Original",
              "originalLanguage": "ja", "year": "2025"}
    catalog["catalog"]["movie"]["metas"].append(second)
    catalog["details"]["movie:tt90000003"] = {"meta": second}

    count = 0

    def source(label, language, seeds):
        nonlocal count
        count += 1
        filename = "video-" + str(count) + ".mp4"
        shutil.copyfile(directory / "video.mp4", directory / filename)
        return {"title": label, "fixtureFile": filename, "seeds": seeds,
                "behaviorHints": {"audioLanguages": [language]}}

    catalog["streams"]["movie:tt90000001"] = {"streams": [
        source("Inglês 1080p MP4 H.264 AAC", "en", 60),
        source("Português 480p MP4 H.264 AAC", "pt-BR", 90),
        source("Francês 480p MP4 H.264 AAC", "fr", 90),
        source("Japonês 2160p MP4 H.264 AAC", "ja", 35),
        source("Português 720p MP4 H.264 AAC", "pt-BR", 8),
        source("Alemão 480p MP4 H.264 AAC", "de", 20),
    ]}
    catalog["streams"]["movie:tt90000003"] = {"streams": [
        source("Português 480p MP4 H.264 AAC", "pt-BR", 90),
        source("Japonês 720p MP4 H.264 AAC", "ja", 70),
        source("Inglês 720p MP4 H.264 AAC", "en", 10),
    ]}
    catalog_path.write_text(json.dumps(catalog, ensure_ascii=False))
    return catalog_path


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--screenshots", type=Path, help="Diretório opcional para capturas sintéticas")
    args = parser.parse_args()
    driver = shutil.which("geckodriver")
    if not driver or not smoke.SERVER.is_file():
        sys.exit("Instale geckodriver e gere a distribuição com ./gradlew :web-server:installDist.")
    with tempfile.TemporaryDirectory(prefix="popcorn-language-e2e-") as directory:
        temp = Path(directory)
        fixture = prepare(temp / "fixtures")
        web_port, driver_port = smoke.available_port(), smoke.available_port()
        while web_port == driver_port:
            driver_port = smoke.available_port()
        web, wd = "http://127.0.0.1:" + str(web_port), "http://127.0.0.1:" + str(driver_port)
        env = os.environ.copy()
        env.update(WEB_HOST="127.0.0.1", WEB_PORT=str(web_port), WEB_DATA_DIR=str(temp / "data"),
                   WEB_FIXTURES=str(fixture), WEB_ROOT=str(ROOT / "web/client"))
        server = browser = session = None
        with (temp / "server.log").open("w+") as server_log, (temp / "driver.log").open("w+") as driver_log:
            try:
                server = subprocess.Popen([str(smoke.SERVER)], env=env, stdout=server_log,
                                          stderr=subprocess.STDOUT, start_new_session=True)
                smoke.wait_until(lambda: smoke.request(web, "GET", "/api/health").get("status") == "ok", "servidor")
                browser = subprocess.Popen([driver, "--port", str(driver_port)], stdout=driver_log,
                                           stderr=subprocess.STDOUT, start_new_session=True)
                smoke.wait_until(lambda: smoke.request(wd, "GET", "/status")["value"]["ready"], "geckodriver")
                result = smoke.request(wd, "POST", "/session", {"capabilities": {"alwaysMatch": {
                    "browserName": "firefox", "moz:firefoxOptions": {"args": ["-headless"]}}}}, timeout=60)
                session = result["value"]["sessionId"]
                base = "/session/" + session

                def execute(script, *args):
                    return smoke.request(wd, "POST", base + "/execute/sync",
                                         {"script": script, "args": list(args)})["value"]

                def exists(selector):
                    return execute("return !!document.querySelector(arguments[0])", selector)

                def click(selector):
                    element = smoke.request(wd, "POST", base + "/element",
                                            {"using": "css selector", "value": selector})["value"][smoke.ELEMENT]
                    smoke.request(wd, "POST", base + "/element/" + element + "/click", {})

                def screenshot(name):
                    if args.screenshots:
                        args.screenshots.mkdir(parents=True, exist_ok=True)
                        image = smoke.request(wd, "GET", base + "/screenshot")["value"]
                        (args.screenshots / name).write_bytes(base64.b64decode(image))

                def install_observers():
                    execute("""
                        const fetchOriginal = window.fetch.bind(window);
                        window.e2e = { streams: {}, seeds: {}, plays: [], playCalls: [] };
                        window.fetch = async (...args) => {
                            const path = new URL(args[0], location.href).pathname;
                            if (path === '/api/play') window.e2e.plays.push(JSON.parse(args[1].body).sourceId);
                            const response = await fetchOriginal(...args);
                            if (path === '/api/streams') {
                                const data = await response.clone().json();
                                for (const stream of data.streams || []) {
                                    window.e2e.streams[stream.id] = stream.label;
                                    window.e2e.seeds[stream.id] = stream.seeds;
                                }
                            }
                            return response;
                        };
                        const play = HTMLMediaElement.prototype.play;
                        HTMLMediaElement.prototype.play = function() {
                            window.e2e.playCalls.push(this.muted);
                            if (!this.muted) return Promise.reject(new DOMException('Audio bloqueado', 'NotAllowedError'));
                            return play.call(this);
                        };
                    """)

                def open_title(title_id):
                    selector = '[data-title-id="' + title_id + '"]'
                    smoke.wait_until(lambda: exists(selector), "cartão " + title_id)
                    click(selector)
                    smoke.wait_until(lambda: exists("#preferred-audio") and exists('#detail-dialog [data-action="play"]:enabled'),
                                     "preferência e botão Assistir")
                    smoke.wait_until(lambda: execute("return Object.keys(window.e2e.streams).length > 0"), "fontes")

                def preference(value):
                    smoke.wait_until(lambda: execute("""
                        const select = document.querySelector('#preferred-audio');
                        return !!select && Array.from(select.options).some(option => option.value === arguments[0]);
                    """, value), "idioma disponível " + value)
                    execute("""
                        const select = document.querySelector('#preferred-audio');
                        if (!Array.from(select.options).some(option => option.value === arguments[0])) throw Error('Idioma ausente');
                        select.value = arguments[0];
                        select.dispatchEvent(new Event('change', {bubbles: true}));
                    """, value)

                def play_and_check(expected, capture=False):
                    before = execute("return window.e2e.plays.length")
                    click('#detail-dialog [data-action="play"]:enabled')
                    smoke.wait_until(lambda: execute("""
                        const video = document.querySelector('#detail-dialog video');
                        return !!video && video.currentTime > 0.2 && !video.paused;
                    """), "autoplay sem segundo clique", 45)
                    result = execute("""
                        const data = window.e2e, video = document.querySelector('#detail-dialog video');
                        return { label: data.streams[data.plays[data.plays.length - 1]], muted: video.muted,
                            calls: data.playCalls.slice(-2),
                            overlay: !!document.querySelector('#detail-dialog [data-action="resume"]') };
                    """)
                    if expected not in (result["label"] or "") or not result["muted"] or result["calls"] != [False, True] or result["overlay"]:
                        raise AssertionError("Seleção/autoplay inesperados: " + str(result))
                    if execute("return window.e2e.plays.length") != before + 1:
                        raise AssertionError("A fonte foi trocada durante o bloqueio de autoplay.")
                    if capture:
                        screenshot("autoplay-sem-som.png")
                    click('#detail-dialog [data-action="close"]')
                    smoke.wait_until(lambda: exists('#detail-dialog[open][data-kind="details"]'), "retorno aos detalhes")

                def check_list_order():
                    click('#detail-dialog .versions summary')
                    smoke.wait_until(lambda: execute("""
                        return document.querySelectorAll('#detail-dialog [data-action="version"]').length ===
                            Object.keys(window.e2e.streams).length;
                    """), "lista completa de versões")
                    seeds = execute("""
                        return Array.from(document.querySelectorAll('#detail-dialog [data-action="version"]'))
                            .map(e => window.e2e.seeds[e.dataset.sourceId]);
                    """)
                    if seeds != sorted(seeds, reverse=True):
                        raise AssertionError("Lista fora de ordem de seeders: " + str(seeds))
                    click('#detail-dialog .versions summary')

                def check_automatic_resolution_fallback():
                    before = execute("return window.e2e.plays.length")
                    execute("""
                        const observer = new MutationObserver(records => {
                            for (const { target: video } of records) {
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
                    """)
                    click('#detail-dialog [data-action="play"]:enabled')
                    smoke.wait_until(lambda: execute("""
                        const video = document.querySelector('#detail-dialog video');
                        return window.e2e.plays.length === arguments[0] + 2 && !!video && video.currentTime > 0.2;
                    """, before), "alternativa automática em outra resolução", 45)
                    labels = execute("return window.e2e.plays.slice(arguments[0]).map(id => window.e2e.streams[id])", before)
                    if len(labels) != 2 or "Português 480p" not in labels[0] or "Japonês 720p" not in labels[1]:
                        raise AssertionError("Ordem de alternativas inesperada: " + str(labels))
                    click('#detail-dialog [data-action="close"]')
                    smoke.wait_until(lambda: exists('#detail-dialog[open][data-kind="details"]'), "retorno após alternativa")

                smoke.request(wd, "POST", base + "/window/rect", {"width": 390, "height": 900})
                smoke.request(wd, "POST", base + "/url", {"url": web})
                install_observers()
                open_title("tt90000001")
                preference("pt-BR")
                check_list_order()
                screenshot("preferencias-tela-estreita.png")
                play_and_check("Português 480p", capture=True)
                preference("fr")
                play_and_check("Francês 480p")
                click('#detail-dialog [data-action="close"]')
                smoke.wait_until(lambda: not exists('#detail-dialog[open]'), "fechamento")
                smoke.request(wd, "POST", base + "/url", {"url": web})
                install_observers()
                open_title("tt90000003")
                if execute("return document.querySelector('#preferred-audio').value") != "fr":
                    raise AssertionError("A preferência não persistiu após recarregar.")
                play_and_check("Português 480p")
                check_automatic_resolution_fallback()
                print("OK: seeders primeiro, idioma no empate, fallback por seeders, persistência e autoplay sem clique.")
            except Exception:
                server_log.flush()
                server_log.seek(0)
                driver_log.flush()
                driver_log.seek(0)
                print("Servidor:\n" + server_log.read()[-2000:], file=sys.stderr)
                print("Geckodriver:\n" + driver_log.read()[-2000:], file=sys.stderr)
                raise
            finally:
                if session:
                    try:
                        smoke.request(wd, "DELETE", "/session/" + session)
                    except (OSError, RuntimeError):
                        pass
                smoke.terminate(browser)
                smoke.terminate(server)


if __name__ == "__main__":
    main()
