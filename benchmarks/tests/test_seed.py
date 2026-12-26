# SPDX-License-Identifier: GPL-3.0-or-later
import importlib.util
import json
from pathlib import Path
import socket
import subprocess
import sys
import tempfile
import time
import unittest
from urllib.error import URLError
from urllib.request import urlopen


@unittest.skipUnless(importlib.util.find_spec("libtorrent"), "libtorrent is not installed")
class SeedTests(unittest.TestCase):
    def test_pause_and_resume_include_existing_and_new_variants(self):
        def free_port():
            with socket.socket() as sock:
                sock.bind(("127.0.0.1", 0))
                return sock.getsockname()[1]

        port, peer_port = free_port(), free_port()
        while peer_port == port:
            peer_port = free_port()
        script = Path(__file__).resolve().parents[1] / "seed.py"
        with tempfile.TemporaryDirectory() as directory:
            fixture = Path(directory) / "plan1-test.mp4"
            fixture.write_bytes(bytes(range(256)) * 2048)
            process = subprocess.Popen([sys.executable, str(script), str(fixture),
                "--http-port", str(port), "--peer-port", str(peer_port),
                "--peer-host", "127.0.0.1", "--tracker-host", "127.0.0.1",
                "--variant-rate", "450000"],
                stdout=subprocess.DEVNULL, stderr=subprocess.PIPE)
            try:
                def request(path):
                    with urlopen(f"http://127.0.0.1:{port}{path}", timeout=2) as response:
                        return response.read()

                for _ in range(100):
                    try:
                        request("/control")
                        break
                    except (URLError, TimeoutError):
                        if process.poll() is not None:
                            self.fail(process.stderr.read().decode())
                        time.sleep(.05)
                else:
                    self.fail("Seeder did not start")

                request("/fixture.torrent?variant=before")
                paused = json.loads(request("/control?paused=1"))
                self.assertEqual((paused["torrentCount"], paused["pausedTorrents"]), (2, 2))
                self.assertEqual(paused["variantUploadLimits"], [450000])
                request("/fixture.torrent?variant=during")
                paused = json.loads(request("/control"))
                self.assertEqual((paused["torrentCount"], paused["pausedTorrents"]), (3, 3))
                resumed = json.loads(request("/control?paused=0"))
                self.assertEqual((resumed["torrentCount"], resumed["pausedTorrents"]), (3, 0))
            finally:
                process.terminate()
                process.communicate(timeout=10)


if __name__ == "__main__":
    unittest.main()
