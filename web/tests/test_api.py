"""Teste de ponta a ponta da API e dos arquivos web, usando mídia sintética local."""

import json
import os
from pathlib import Path
import signal
import socket
import subprocess
import tempfile
import time
import unittest
from html.parser import HTMLParser
from urllib.error import HTTPError, URLError
from urllib.parse import urlencode, urljoin, urlsplit
from urllib.request import ProxyHandler, Request, build_opener

from prepare_fixture import ROOT, bencode, prepare


HTTP = build_opener(ProxyHandler({}))


class Assets(HTMLParser):
    def __init__(self):
        super().__init__()
        self.urls = []

    def handle_starttag(self, tag, attrs):
        attrs = dict(attrs)
        if tag in ("script", "img") and attrs.get("src"):
            self.urls.append(attrs["src"])
        if tag == "link" and attrs.get("rel") == "stylesheet" and attrs.get("href"):
            self.urls.append(attrs["href"])


def available_port():
    with socket.socket() as sock:
        sock.bind(("127.0.0.1", 0))
        return sock.getsockname()[1]


class WebIntegrationTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.temp = tempfile.TemporaryDirectory(prefix="popcorn-web-test-")
        cls.addClassCleanup(cls.temp.cleanup)
        directory = Path(cls.temp.name)
        cls.fixture = prepare(directory / "fixture")
        cls.video = cls.fixture.with_name("video.mp4").read_bytes()
        torrent = cls.fixture.with_name("video.torrent").read_bytes()
        cls.fixture.with_name("unsafe.torrent").write_bytes(
            b"d8:announce" + bencode(b"http://127.0.0.1:1/announce") + torrent[1:]
        )
        fixture_data = json.loads(cls.fixture.read_text(encoding="utf-8"))
        fixture_data["streams"]["movie:tt90000003"] = {
            "streams": [{"title": "Torrent com tracker inválido", "fixtureTorrent": "unsafe.torrent"}]
        }
        cls.fixture.write_text(json.dumps(fixture_data, ensure_ascii=False), encoding="utf-8")
        cls.log_path = directory / "server.log"
        cls.log = cls.log_path.open("w+", encoding="utf-8")
        cls.addClassCleanup(cls.log.close)
        port = available_port()
        cls.base = f"http://127.0.0.1:{port}"
        env = {
            **os.environ,
            "WEB_HOST": "127.0.0.1",
            "WEB_PORT": str(port),
            "WEB_DATA_DIR": str(cls.fixture.parent / "data"),
            "WEB_FIXTURES": str(cls.fixture),
        }
        env.pop("WEB_ROOT", None)
        if os.environ.get("WEB_TEST_DIST") == "1":
            launcher = ROOT / "web/server/build/install/popcorntime-web/bin/popcorntime-web"
            if not launcher.is_file():
                raise RuntimeError("Gere a distribuição com ./gradlew :web-server:installDist.")
            command = [str(launcher)]
        else:
            command = [str(ROOT / "gradlew"), "--no-daemon", "--console=plain", ":web-server:run"]
        cls.process = subprocess.Popen(
            command,
            cwd=ROOT, env=env, stdout=cls.log, stderr=subprocess.STDOUT,
            start_new_session=True,
        )
        cls.addClassCleanup(cls.stop_server)
        deadline = time.monotonic() + 240
        while time.monotonic() < deadline:
            if cls.process.poll() is not None:
                break
            try:
                status, _, body = cls.request("/api/health", timeout=1)
                if status == 200 and json.loads(body).get("status") == "ok":
                    return
            except (OSError, URLError, ValueError):
                pass
            time.sleep(0.5)
        cls.log.flush()
        raise RuntimeError("Servidor não iniciou. Saída do Gradle\n" + cls.log_path.read_text()[-8000:])

    @classmethod
    def stop_server(cls):
        if cls.process.poll() is None:
            os.killpg(cls.process.pid, signal.SIGTERM)
            try:
                cls.process.wait(timeout=15)
            except subprocess.TimeoutExpired:
                os.killpg(cls.process.pid, signal.SIGKILL)
                cls.process.wait()

    @classmethod
    def request(cls, path, method="GET", data=None, headers=None, timeout=15):
        headers = dict(headers or {})
        if data is not None:
            data = json.dumps(data).encode("utf-8")
            headers["Content-Type"] = "application/json"
        req = Request(cls.base + path, data=data, headers=headers, method=method)
        try:
            response = HTTP.open(req, timeout=timeout)
        except HTTPError as error:
            response = error
        with response:
            return response.status, response.headers, response.read()

    def api(self, path, method="GET", data=None):
        status, headers, body = self.request(path, method, data)
        self.assertIn("application/json", headers.get("Content-Type", ""))
        return status, json.loads(body)

    def test_browser_assets(self):
        status, headers, body = self.request("/")
        self.assertEqual(status, 200)
        self.assertIn("text/html", headers.get("Content-Type", ""))
        self.assertIn("frame-ancestors 'none'", headers.get("Content-Security-Policy", ""))
        self.assertEqual(headers.get("X-Content-Type-Options"), "nosniff")
        html = body.decode("utf-8")
        self.assertIn("<html", html.lower())
        parser = Assets()
        parser.feed(html)
        self.assertTrue(any(urlsplit(url).path.endswith(".js") for url in parser.urls))
        self.assertTrue(any(urlsplit(url).path.endswith(".css") for url in parser.urls))
        for url in parser.urls:
            resolved = urlsplit(urljoin(self.base + "/", url))
            if resolved.netloc != urlsplit(self.base).netloc:
                continue
            with self.subTest(asset=url):
                path = resolved.path + ("?" + resolved.query if resolved.query else "")
                status, _, content = self.request(path)
                self.assertEqual(status, 200)
                self.assertTrue(content)

    def test_catalog_search_and_details(self):
        status, catalog = self.api("/api/catalog?" + urlencode({"type": "movie", "page": 1}))
        self.assertEqual(status, 200)
        self.assertEqual([item["id"] for item in catalog["titles"]], ["tt90000001"])
        movie = catalog["titles"][0]
        self.assertEqual(movie["background"], "/assets/feature-art.svg")
        self.assertEqual(movie["genres"], ["Drama", "Aventura"])
        self.assertEqual(movie["runtime"], "94 min")
        status, details = self.api("/api/details?" + urlencode({"type": "movie", "id": movie["id"]}))
        self.assertEqual(status, 200)
        self.assertEqual(details["title"]["background"], movie["background"])
        self.assertEqual(details["title"]["genres"], movie["genres"])
        self.assertEqual(details["title"]["runtime"], "1h 34min")
        status, catalog = self.api("/api/catalog?" + urlencode({"type": "series", "search": "série"}))
        self.assertEqual(status, 200)
        self.assertEqual([item["id"] for item in catalog["titles"]], ["tt90000002"])
        status, details = self.api("/api/details?" + urlencode({"type": "series", "id": "tt90000002"}))
        self.assertEqual(status, 200)
        self.assertEqual(details["title"]["id"], "tt90000002")
        for field in ("background", "genres", "runtime"):
            self.assertNotIn(field, details["title"])
        episode = details["title"]["episodes"][0]
        self.assertEqual((episode["id"], episode["season"], episode["number"]), ("tt90000002:1:1", 1, 1))

    def test_streams_and_playback(self):
        for media_type, media_id in (("movie", "tt90000001"), ("series", "tt90000002:1:1")):
            with self.subTest(media_type=media_type):
                status, result = self.api("/api/streams?" + urlencode({"type": media_type, "id": media_id}))
                self.assertEqual(status, 200)
                self.assertEqual(result["streams"][0]["filename"], "video.mp4")
                source_id = result["streams"][0]["id"]
                status, result = self.api("/api/play", "POST", {"sourceId": source_id})
                self.assertEqual(status, 200)
                session = result["sessionId"]
                try:
                    deadline = time.monotonic() + 10
                    while True:
                        status, state = self.api("/api/session?" + urlencode({"sessionId": session}))
                        self.assertEqual(status, 200)
                        if state["state"] != "preparing" or time.monotonic() >= deadline:
                            break
                        time.sleep(0.1)
                    self.assertEqual(state["state"], "ready", state)
                    self.assertEqual(state["phase"], "ready")
                    self.assertEqual(state["progress"], 1)
                    self.assertGreaterEqual(state["elapsedMs"], 0)
                    self.assertGreaterEqual(state["stalledMs"], 0)
                    self.assertIsNone(state["errorCode"])
                    self.assertNotIn("magnet:", json.dumps(state))
                    video_url = result["url"]
                    self.assertTrue(video_url.startswith("/api/video/"))
                    status, headers, content = self.request(video_url, headers={"Range": "bytes=0-63"})
                    self.assertEqual(status, 206)
                    self.assertEqual(headers.get("Content-Range"), f"bytes 0-63/{len(self.video)}")
                    self.assertEqual(content, self.video[:64])
                    status, headers, content = self.request(video_url, method="HEAD")
                    self.assertEqual(status, 200)
                    self.assertEqual(int(headers["Content-Length"]), len(self.video))
                    self.assertEqual(content, b"")
                    status, headers, _ = self.request(
                        video_url, headers={"Range": f"bytes={len(self.video) + 1}-"}
                    )
                    self.assertEqual(status, 416)
                    self.assertEqual(headers.get("Content-Range"), f"bytes */{len(self.video)}")
                finally:
                    status, result = self.api("/api/stop", "POST", {"sessionId": session})
                    self.assertEqual(status, 200)
                    self.assertTrue(result["ok"])

    def test_invalid_requests_and_static_traversal(self):
        for path in ("/api/catalog?type=invalid", "/api/details?type=movie&id=missing"):
            with self.subTest(path=path):
                status, result = self.api(path)
                self.assertIn(status, (400, 404))
                self.assertTrue(result["error"])
        status, result = self.api("/api/play", "POST", {"sourceId": "missing"})
        self.assertIn(status, (400, 404))
        self.assertTrue(result["error"])
        for path in ("/%2e%2e/settings.gradle", "/../settings.gradle", "/api/missing"):
            with self.subTest(path=path):
                status, _, body = self.request(path)
                self.assertIn(status, (400, 403, 404))
                self.assertNotIn(b"rootProject.name", body)

    def test_adaptive_playback_and_probe(self):
        status, headers, payload = self.request("/api/probe?bytes=4096")
        self.assertEqual(status, 200)
        self.assertEqual(headers.get("Cache-Control"), "no-store")
        self.assertEqual(len(payload), 4096)
        self.assertEqual(self.api("/api/probe?bytes=262145")[0], 400)
        status, state = self.api("/api/adaptive/status?probe=off")
        self.assertEqual(status, 200)
        self.assertFalse(state["testing"])
        self.assertIn(state["origin"], ("probe", "unknown"))
        status, streams = self.api("/api/streams?type=movie&id=tt90000001")
        self.assertEqual(status, 200)
        ids = [stream["id"] for stream in streams["streams"]]
        profile = {"screenHeight": 1440, "bandwidthKbps": 48000, "ramMb": 8192,
                   "freeBytes": 10 * 1024**3, "supportedCodecs": ["avc"]}
        status, ceiling = self.api("/api/adaptive", "POST", {"profile": profile, "sourceIds": []})
        self.assertEqual(status, 200)
        self.assertEqual(ceiling["ceiling"], 1440)
        self.assertEqual(ceiling["warningCeiling"], 1440)
        status, provisional = self.api("/api/adaptive", "POST", {
            "profile": {**profile, "bandwidthKbps": None}, "sourceIds": []})
        self.assertEqual(status, 200)
        self.assertEqual(provisional["ceiling"], 720)
        self.assertEqual(provisional["warningCeiling"], 1440)
        status, unavailable = self.api("/api/adaptive", "POST", {
            "profile": {**profile, "bandwidthKbps": 0}, "sourceIds": []})
        self.assertEqual(status, 200)
        self.assertEqual(unavailable["warningCeiling"], 0)
        status, decision = self.api("/api/adaptive", "POST", {"profile": profile, "sourceIds": ids + ids})
        self.assertEqual(status, 200)
        self.assertEqual(len(decision["orderedIds"]), len(set(decision["orderedIds"])))
        self.assertEqual(len(decision["compatibleIds"]), len(set(decision["compatibleIds"])))
        self.assertTrue(set(decision["orderedIds"]).issubset(decision["compatibleIds"]))
        self.assertIn(decision["sourceId"], ids)
        self.assertEqual(decision["sourceId"], decision["orderedIds"][0])
        status, limited = self.api("/api/adaptive", "POST", {
            "profile": {**profile, "screenHeight": 360}, "sourceIds": ids})
        self.assertEqual(status, 200)
        self.assertIsNone(limited["sourceId"])
        self.assertEqual(limited["orderedIds"], [])
        self.assertEqual(set(limited["compatibleIds"]), set(ids))
        status, manual = self.api("/api/adaptive", "POST", {
            "profile": {**profile, "overrideHeight": 720}, "sourceIds": ids})
        self.assertEqual(status, 200)
        self.assertEqual(manual["height"], 720)
        self.assertEqual(manual["confidence"], "manual")
        self.assertEqual(self.api("/api/adaptive", "POST", {
            "profile": {**profile, "overrideHeight": 999}, "sourceIds": ids})[0], 400)
        self.assertEqual(self.api("/api/adaptive", "POST", {
            "profile": profile, "sourceIds": ["invalid"]})[0], 400)
        status, blocked = self.api("/api/adaptive", "POST", {
            "profile": {**profile, "freeBytes": 0}, "sourceIds": ids})
        self.assertEqual(status, 200)
        self.assertIsNone(blocked["sourceId"])

    def test_attempt_cancellation_and_idempotent_play(self):
        status, result = self.api("/api/streams?type=movie&id=tt90000001")
        self.assertEqual(status, 200)
        source = result["streams"][0]["id"]
        before = "a" * 32
        after = "b" * 32
        for _ in range(2):
            self.assertEqual(self.api("/api/stop", "POST", {"attemptId": before})[0], 200)
        status, _ = self.api("/api/play", "POST", {"sourceId": source, "attemptId": before})
        self.assertEqual(status, 409)

        status, first = self.api("/api/play", "POST", {"sourceId": source, "attemptId": after})
        self.assertEqual(status, 200)
        try:
            status, repeated = self.api("/api/play", "POST", {"sourceId": source, "attemptId": after})
            self.assertEqual(status, 200)
            self.assertEqual(first["sessionId"], repeated["sessionId"])
            self.assertEqual(self.api("/api/stop", "POST", {"attemptId": after})[0], 200)
            self.assertEqual(self.api("/api/session?sessionId=" + first["sessionId"])[0], 404)
            self.assertEqual(self.api(first["url"])[0], 404)
            self.assertEqual(self.api("/api/stop", "POST", {"attemptId": after})[0], 200)
            self.assertEqual(self.api("/api/play", "POST", {"sourceId": source, "attemptId": after})[0], 409)
        finally:
            self.api("/api/stop", "POST", {"sessionId": first["sessionId"]})
        for invalid in ("short", "z" * 32, 123, None):
            with self.subTest(attempt=invalid):
                self.assertEqual(self.api("/api/play", "POST", {"sourceId": source, "attemptId": invalid})[0], 400)
        self.assertEqual(self.api("/api/stop", "POST", {
            "sessionId": first["sessionId"], "attemptId": after
        })[0], 400)

    def test_manual_source_validation(self):
        magnet = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567"
        status, result = self.api("/api/sources", "POST", {"location": magnet})
        self.assertEqual(status, 200)
        self.assertTrue(result["sourceId"])
        for location in ("file:///etc/passwd", "http://127.0.0.1:80/", "magnet:?xt=invalid"):
            with self.subTest(location=location):
                status, result = self.api("/api/sources", "POST", {"location": location})
                self.assertIn(status, (400, 404))
                self.assertTrue(result["error"])

    def test_native_torrent_proxy(self):
        status, result = self.api("/api/streams?" + urlencode({"type": "movie", "id": "tt90000001"}))
        self.assertEqual(status, 200)
        torrent = next(stream for stream in result["streams"] if "Torrent sintético" in stream["label"])
        status, result = self.api("/api/play", "POST", {"sourceId": torrent["id"]})
        self.assertEqual(status, 200)
        session, video_url = result["sessionId"], result["url"]
        session_path = "/api/session?" + urlencode({"sessionId": session})
        try:
            # A browser can attach the player as soon as /api/play returns.
            # Its first media request must wait for the torrent instead of getting 409.
            status, headers, content = self.request(video_url, method="HEAD", timeout=75)
            self.assertEqual(status, 200)
            self.assertEqual(int(headers["Content-Length"]), len(self.video))
            self.assertEqual(content, b"")
            deadline = time.monotonic() + 60
            while True:
                status, state = self.api(session_path)
                self.assertEqual(status, 200)
                if state["state"] != "preparing" or time.monotonic() >= deadline:
                    break
                time.sleep(0.1)
            self.assertEqual(state["state"], "ready", state)
            status, headers, content = self.request(video_url, method="HEAD")
            self.assertEqual(status, 200)
            self.assertEqual(int(headers["Content-Length"]), len(self.video))
            self.assertEqual(content, b"")
            # O intervalo cruza uma fronteira de peças do torrent v1.
            status, headers, content = self.request(
                video_url, headers={"Range": "bytes=16000-35000"}, timeout=75
            )
            self.assertEqual(status, 206)
            self.assertEqual(headers.get("Content-Range"), f"bytes 16000-35000/{len(self.video)}")
            self.assertEqual(content, self.video[16000:35001])
            status, _, content = self.request(
                video_url, headers={"Range": "bytes=-32"}, timeout=75
            )
            self.assertEqual(status, 206)
            self.assertEqual(content, self.video[-32:])
        finally:
            status, result = self.api("/api/stop", "POST", {"sessionId": session})
            self.assertEqual(status, 200)
            self.assertTrue(result["ok"])
        self.assertEqual(self.api(session_path)[0], 404)
        self.assertEqual(self.request(video_url)[0], 404)

    def test_fixture_torrent_rejects_network_metadata(self):
        status, result = self.api("/api/streams?" + urlencode({"type": "movie", "id": "tt90000003"}))
        self.assertEqual(status, 200)
        status, result = self.api("/api/play", "POST", {"sourceId": result["streams"][0]["id"]})
        self.assertEqual(status, 200)
        session = result["sessionId"]
        try:
            deadline = time.monotonic() + 10
            while True:
                status, state = self.api("/api/session?" + urlencode({"sessionId": session}))
                self.assertEqual(status, 200)
                if state["state"] != "preparing" or time.monotonic() >= deadline:
                    break
                time.sleep(0.1)
            self.assertEqual(state["state"], "error", state)
        finally:
            self.api("/api/stop", "POST", {"sessionId": session})

    def test_browser_origin_and_host_restrictions(self):
        for headers in (
            {"Host": "untrusted.example"},
            {"Origin": "https://untrusted.example"},
            {"Sec-Fetch-Site": "cross-site"},
        ):
            with self.subTest(headers=headers):
                status, _, body = self.request("/api/health", headers=headers)
                self.assertEqual(status, 403)
                self.assertTrue(json.loads(body)["error"])


if __name__ == "__main__":
    unittest.main()
