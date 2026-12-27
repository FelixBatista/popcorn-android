#!/usr/bin/env python3
"""Teste opcional de torrent sintético em WebKitGTK 4.1 com GTK 3."""

import argparse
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
import urllib.request

import gi

gi.require_version("Gtk", "3.0")
gi.require_version("WebKit2", "4.1")
from gi.repository import GLib, Gtk, WebKit2

ROOT = Path(__file__).resolve().parents[1]
CLASSPATH = ROOT / "web/server/build/torrent-browser-test-classpath.txt"
OPENER = urllib.request.build_opener(urllib.request.ProxyHandler({}))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--simulate-blocked-audio", action="store_true",
                        help="Bloqueia a primeira chamada com áudio e valida o início mudo sem clique")
    args = parser.parse_args()
    java = shutil.which("java")
    gst = shutil.which("gst-launch-1.0")
    if not java or not gst or not CLASSPATH.is_file():
        sys.exit("Gere :web-server:torrentBrowserFixtureClasspath e instale Java e GStreamer.")

    with tempfile.TemporaryDirectory(prefix="popcorn-webkit-torrent-") as directory:
        temp = Path(directory)
        subprocess.run([sys.executable, str(ROOT / "web/tests/prepare_fixture.py"), str(temp)],
                       check=True, stdout=subprocess.DEVNULL)
        (temp / "data/downloads/video.mp4").unlink()
        # WebKitGTK installations may lack H.264. Generate a silent VP8 fixture locally.
        video = temp / "video.webm"
        subprocess.run([gst, "-q", "videotestsrc", "num-buffers=120", "!",
                        "video/x-raw,format=I420,width=640,height=360,framerate=30/1", "!",
                        "vp8enc", "deadline=1", "!", "webmmux", "!", "filesink",
                        "location=" + str(video)], check=True)
        with socket.socket() as sock:
            sock.bind(("127.0.0.1", 0))
            port = sock.getsockname()[1]
        url = f"http://127.0.0.1:{port}"
        env = os.environ.copy()
        env.update(BROWSER_FIXTURE_DIR=str(temp), BROWSER_FIXTURE_PORT=str(port),
                   BROWSER_FIXTURE_WEB_ROOT=str(ROOT / "web/client"), BROWSER_FIXTURE_VIDEO=str(video),
                   JAVA_TOOL_OPTIONS=f"-Djava.io.tmpdir={temp} -XX:-CreateCoredumpOnCrash")
        jsig = Path(java).resolve().parents[1] / "lib/libjsig.so"
        if sys.platform.startswith("linux") and jsig.exists():
            env["LD_PRELOAD"] = str(jsig) + (":" + env["LD_PRELOAD"] if env.get("LD_PRELOAD") else "")
        with (temp / "server.log").open("w+") as output:
            server = subprocess.Popen(
                [java, "--add-modules=jdk.httpserver", "-cp", CLASSPATH.read_text(),
                 "org.popcorntime.web.TorrentBrowserFixtureKt"],
                env=env, stdout=output, stderr=subprocess.STDOUT, start_new_session=True,
            )
            result = 1
            try:
                for _ in range(100):
                    try:
                        with OPENER.open(url + "/api/health", timeout=1) as response:
                            if json.load(response)["status"] == "ok":
                                break
                    except OSError:
                        time.sleep(0.25)
                else:
                    raise RuntimeError("Servidor sintético indisponível")

                view = WebKit2.WebView()
                view.get_settings().set_user_agent(
                    "Mozilla/5.0 (iPhone; CPU iPhone OS 15_7 like Mac OS X) "
                    "AppleWebKit/605.1.15 (KHTML, like Gecko) Version/15.6 Mobile/15E148 Safari/604.1"
                )
                view.get_settings().set_media_playback_allows_inline(True)
                # The test clicks programmatically. Gesture-blocked playback is covered in the JS tests.
                view.get_settings().set_media_playback_requires_user_gesture(False)
                window = Gtk.Window()
                window.set_default_size(390, 844)
                window.add(view)
                window.show_all()
                deadline = time.monotonic() + 50
                pending = False
                seen_preparation = False
                last_state = None
                evaluation_errors = 0

                def finish(code):
                    nonlocal result
                    result = code
                    Gtk.main_quit()

                def sample_done(webview, response, *_):
                    nonlocal pending, seen_preparation, last_state, evaluation_errors
                    pending = False
                    try:
                        state = json.loads(webview.evaluate_javascript_finish(response).to_string())
                        last_state = state
                        seen_preparation = seen_preparation or state.get("preparing", False)
                        if state.get("error"):
                            print("FALHOU: erro de mídia", state["error"], flush=True)
                            finish(1)
                        elif state.get("preparationError"):
                            print("FALHOU: preparação no WebKitGTK", state, flush=True)
                            finish(1)
                        elif state.get("time", 0) > 0.2 and state.get("width", 0) > 0:
                            if not seen_preparation:
                                print("FALHOU: preparação não observada", flush=True)
                                finish(1)
                            elif args.simulate_blocked_audio and (
                                not state.get("muted") or state.get("playCalls") != [False, True]
                                or state.get("resumeOverlay")
                            ):
                                print("FALHOU: autoplay mudo sem clique não confirmado", state, flush=True)
                                finish(1)
                            else:
                                print("PASSOU: WebKitGTK mostrou a preparação e reproduziu vídeo via torrent"
                                      + (" com autoplay mudo sem clique adicional" if args.simulate_blocked_audio else ""),
                                      flush=True)
                                finish(0)
                    except Exception as error:
                        evaluation_errors += 1
                        if evaluation_errors <= 3:
                            print("Falha na avaliação WebKit", type(error).__name__, flush=True)

                def sample():
                    nonlocal pending
                    if time.monotonic() >= deadline:
                        print("FALHOU: tempo esgotado no WebKitGTK", last_state, flush=True)
                        finish(1)
                        return False
                    if not pending:
                        pending = True
                        view.evaluate_javascript("""
                            (() => {
                              const s = window.webkitTest || (window.webkitTest = {});
                              if (!s.instrumented) {
                                s.instrumented = true;
                                s.fetches = [];
                                s.playCalls = [];
                                if (__SIMULATE_BLOCKED_AUDIO__) {
                                  const play = HTMLMediaElement.prototype.play;
                                  HTMLMediaElement.prototype.play = function() {
                                    s.playCalls.push(this.muted);
                                    if (!this.muted) {
                                      return Promise.reject(new DOMException('Áudio bloqueado', 'NotAllowedError'));
                                    }
                                    return play.call(this);
                                  };
                                }
                                const original = window.fetch.bind(window);
                                window.fetch = (...args) => {
                                  const path = new URL(args[0], location.href).pathname;
                                  if (!['/api/play', '/api/session'].includes(path)) return original(...args);
                                  const entry = {path, status: 'pending'};
                                  s.fetches.push(entry);
                                  if (s.fetches.length > 8) s.fetches.shift();
                                  return original(...args).then(response => {
                                    entry.status = response.status;
                                    return response;
                                  }, error => { entry.status = error.name; throw error; });
                                };
                              }
                              const card = document.querySelector('[data-title-id="tt90000001"]');
                              if (card && !s.opened) { s.opened = true; card.click(); }
                              const play = document.querySelector('#detail-dialog [data-action="play"]:enabled');
                              const quality = document.querySelector('#quality-select');
                              if (play && quality && !quality.disabled && !s.started) {
                                s.started = true;
                                quality.value = '360';
                                quality.dispatchEvent(new Event('change', {bubbles:true}));
                                play.click();
                              }
                              const v = document.querySelector('#detail-dialog video');
                              return JSON.stringify({
                                preparing: !!document.querySelector('.playback-preparation') && !v,
                                ready: document.readyState, card: !!card, opened: !!s.opened,
                                started: !!s.started, quality: quality ? quality.value : null,
                                play: !!play, video: !!v,
                                status: document.querySelector('.preparation-status')?.textContent || '',
                                preparationError: !!document.querySelector('.playback-preparation [role="alert"]'),
                                fetches: s.fetches,
                                time: v ? v.currentTime : 0, width: v ? v.videoWidth : 0,
                                muted: v ? v.muted : false, playCalls: s.playCalls,
                                resumeOverlay: !!document.querySelector('#detail-dialog [data-action="resume"]'),
                                error: v && v.error ? v.error.code : null
                              });
                            })()
                        """.replace("__SIMULATE_BLOCKED_AUDIO__", "true" if args.simulate_blocked_audio else "false"),
                            -1, None, None, None, sample_done, None)
                    return True

                view.connect("web-process-terminated", lambda *_: finish(1))
                GLib.timeout_add(200, sample)
                view.load_uri(url)
                Gtk.main()
            finally:
                if server.poll() is None:
                    os.killpg(server.pid, signal.SIGTERM)
                    try:
                        server.wait(timeout=12)
                    except subprocess.TimeoutExpired:
                        os.killpg(server.pid, signal.SIGKILL)
                        server.wait()
            return result


if __name__ == "__main__":
    sys.exit(main())
