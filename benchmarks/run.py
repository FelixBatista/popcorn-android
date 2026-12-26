#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Run comparable, local-only playback measurements on one explicitly selected emulator."""
import argparse
from contextlib import contextmanager
import hashlib
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import math
import os
from pathlib import Path
import re
import shlex
import shutil
import statistics
import subprocess
import threading
import time
import urllib.request
import urllib.parse
import uuid

ROOT = Path(__file__).resolve().parents[1]
PACKAGES = {"mobile": "org.popcorntime.android.modern", "tv": "org.popcorntime.android.modern.tv.dev"}


def percentile(values, fraction):
    values = sorted(v for v in values if isinstance(v, (int, float)) and math.isfinite(v))
    return values[max(0, math.ceil(len(values) * fraction) - 1)] if values else None


def checksum(path):
    digest = hashlib.sha256()
    with path.open("rb") as source:
        for chunk in iter(lambda: source.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def variant_url(base):
    parts = urllib.parse.urlsplit(base)
    query = [(key, value) for key, value in urllib.parse.parse_qsl(parts.query) if key != "variant"]
    query.append(("variant", uuid.uuid4().hex))
    return urllib.parse.urlunsplit(parts._replace(query=urllib.parse.urlencode(query)))


def instrument_timeout(args):
    """Bound a lost ADB connection while allowing explicitly long playback."""
    if args.get("scenario") == "stage":
        return 3600
    iterations = max(1, int(args.get("iterations", 1)))
    per_run_ms = (int(args.get("loadingTimeoutMs", 60000)) +
                  int(args.get("frameTimeoutMs", 20000)) +
                  int(args.get("warmupMs", 0)) + int(args.get("durationMs", 0)))
    exercise_seconds = 180 if args.get("exercise", "none") != "none" else 0
    return max(120, iterations * per_run_ms / 1000 +
               int(args.get("actions", 0)) * 5 +
               int(args.get("awaitCompleteMs", 0)) / 1000 + exercise_seconds + 60)


class Device:
    def __init__(self, adb, serial):
        self.prefix = [adb, "-s", serial]

    def run(self, *args, timeout=120, check=True):
        result = subprocess.run(self.prefix + list(args), capture_output=True, text=True, timeout=timeout)
        if check and result.returncode:
            raise RuntimeError(f"adb {args[0]} failed: {result.stderr.strip()}")
        return result.stdout.strip()

    def shell(self, *args, **kwargs):
        return self.run("shell", shlex.join(str(a) for a in args), **kwargs)

    def instrument(self, target, **args):
        component = f"org.popcorntime.benchmark.{target}/org.popcorntime.benchmark.BenchmarkInstrumentation"
        options = [item for key, value in args.items() for item in ("-e", key, str(value))]
        raw = self.shell("am", "instrument", "-w", *options, component,
                         timeout=instrument_timeout(args))
        match = re.search(r"BENCHMARK_JSON=(\{[^\n]*\})", raw)
        if not match:
            raise RuntimeError("Instrumentation returned no JSON: " + raw[-1200:])
        return json.loads(match.group(1)), raw

    def metadata(self, package):
        props = {key: self.shell("getprop", prop) for key, prop in {
            "model": "ro.product.model", "api": "ro.build.version.sdk",
            "abi": "ro.product.cpu.abi", "build": "ro.build.fingerprint"
        }.items()}
        props["display"] = self.shell("wm", "size")
        props["storage"] = self.shell("df", "-k", "/data")
        props["packageVersion"] = next((line.strip() for line in self.shell("dumpsys", "package", package).splitlines()
                                         if "versionName=" in line), None)
        return props


def ensure_reverse(device, port):
    """Reuse our tracker mapping and retry transient adb listener collisions."""
    address = f"tcp:{port}"
    last_error = None
    for attempt in range(5):
        mappings = [line.split() for line in device.run("reverse", "--list").splitlines()]
        for mapping in mappings:
            if len(mapping) >= 2 and mapping[-2] == address:
                if mapping[-1] == address:
                    return
                raise RuntimeError(f"adb reverse {address} already maps to {mapping[-1]}")
        try:
            device.run("reverse", "--no-rebind", address, address)
            return
        except RuntimeError as error:
            last_error = error
            if attempt < 4:
                time.sleep(0.5)
    raise last_error


def control(url, query):
    with urllib.request.urlopen(url + "/control?" + query, timeout=5) as response:
        return json.load(response)


@contextmanager
def fixture_server(device, fixture):
    """Expose exactly one fixture to the selected device for the duration of staging."""
    class Handler(BaseHTTPRequestHandler):
        def do_GET(self):
            if self.path != "/fixture":
                self.send_error(404)
                return
            self.send_response(200)
            self.send_header("Content-Length", str(fixture.stat().st_size))
            self.end_headers()
            with fixture.open("rb") as source:
                shutil.copyfileobj(source, self.wfile)

        def log_message(self, *_):
            pass

    with ThreadingHTTPServer(("127.0.0.1", 0), Handler) as server:
        port = server.server_address[1]
        thread = threading.Thread(target=server.serve_forever, daemon=True)
        thread.start()
        try:
            device.run("reverse", "--no-rebind", f"tcp:{port}", f"tcp:{port}")
            try:
                yield f"http://127.0.0.1:{port}/fixture"
            finally:
                device.run("reverse", "--remove", f"tcp:{port}", check=False)
        finally:
            server.shutdown()
            thread.join()


def summarize(samples):
    good = [s for s in samples if "snapshot" in s]
    frames = [s["firstFrameMs"] for s in good if s.get("firstFrameMs") is not None]
    data_frames = [s.get("dataToFrameMs") for s in good]
    actions = [a for s in good for a in s.get("actions", [])]
    ui = sum(s.get("uiFrames", 0) for s in good)
    slow = sum(s.get("slowUiFrames", 0) for s in good)
    # Older harnesses did not report dropped or unavailable UI timing reports.
    # Missing coverage must remain unknown for those runs.
    action_samples = [s for s in good if s.get("actions")]
    has_coverage = bool(action_samples) and all(
        "uiMetricReportsDropped" in s and "uiMetricReportsUnavailable" in s for s in action_samples)
    dropped = sum(s["uiMetricReportsDropped"] for s in action_samples) if has_coverage else None
    unavailable = sum(s["uiMetricReportsUnavailable"] for s in action_samples) if has_coverage else None
    coverage = (100 * ui / (ui + dropped + unavailable)
                if has_coverage and ui + dropped + unavailable > 0 else None)
    return {
        "runs": len(samples), "runsWithFrame": len(frames),
        "firstFrameP95Ms": percentile(frames, .95), "dataToFrameP95Ms": percentile(data_frames, .95),
        "visualActionP95Ms": percentile([a.get("visualMs") for a in actions], .95),
        "confirmedActionP95Ms": percentile([a.get("confirmedMs") for a in actions], .95),
        "actions": len(actions), "visualActions": sum(a.get("visualMs") is not None for a in actions),
        "confirmedActions": sum(a.get("confirmedMs") is not None for a in actions),
        "uiFrames": ui, "slowUiPercent": 100 * slow / ui if ui else None,
        "uiMetricReportsDropped": dropped, "uiMetricReportsUnavailable": unavailable,
        "uiMetricReportCoveragePercent": coverage,
        "videoLossPercent": None, "medianPssKiB": None,
    }


def video_metrics(samples):
    """Keep losses in stable windows and in the full playback snapshot."""
    windows = []
    total_losses = []
    for sample in samples:
        displayed, lost = sample.get("stableDisplayedFrames"), sample.get("stableLostFrames")
        if (isinstance(displayed, int) and isinstance(lost, int) and
                displayed >= 0 and lost >= 0 and displayed + lost > 0):
            windows.append((displayed, lost))
        total_lost = (sample.get("snapshot") or {}).get("lostFrames")
        if isinstance(total_lost, int) and total_lost >= 0:
            total_losses.append(total_lost)
    losses = [100 * lost / (displayed + lost) for displayed, lost in windows]
    return {
        "videoLossPercent": statistics.median(losses) if losses else None,
        "videoLossMaxPercent": max(losses) if losses else None,
        "videoMetricSamples": len(windows),
        "videoLostFrames": sum(lost for _, lost in windows) if windows else None,
        "videoDisplayedFrames": sum(displayed for displayed, _ in windows) if windows else None,
        "videoTotalMetricSamples": len(total_losses),
        "videoTotalLostFrames": sum(total_losses) if total_losses else None,
    }


def needs_fixture_stage(scenario, stage_only=False):
    """Torrent-only runs do not consume a second, local copy of the fixture."""
    return stage_only or scenario in ("local", "all")


def playback_failed(report):
    """An incomplete run must also be visible to automation through its exit code."""
    return bool(report.get("completeWarmupError")) or any(
        scenario.get("error") or not scenario.get("summary", {}).get("runsWithFrame") or
        scenario["summary"]["runsWithFrame"] != scenario["summary"]["runs"] or
        any(sample.get("longInterruption") for sample in scenario.get("samples", []))
        for scenario in report.get("scenarios", {}).values()
    )


def exercise_error(samples, exercise):
    """Treat failed behavioral assertions as a failed benchmark, even with a first frame."""
    if exercise == "memory-reopen":
        if len(samples) != 2 or any(not s.get("firstFrameMs") for s in samples):
            return "memory-reopen requires two successful player openings"
        during = [s.get("memoryDuring", {}) for s in samples]
        closed = [s.get("memoryAfterClose", {}) for s in samples]
        if not all(c.get("playerClosed") is True for c in closed):
            return "memory-reopen did not close the player"
        pids = {m.get("pid") for m in during + closed}
        return "memory-reopen changed process" if None in pids or len(pids) != 1 else None
    required = {
        "service-rebind": ("initiallyBound", "detached", "reconnected", "positionAdvanced"),
        "recovery": ("waitingObserved", "pauseConfirmed", "pausePreservedAfterNetwork", "resumedAtTarget"),
        "retry": ("waitingObserved", "pauseConfirmed", "pausePreservedAfterNetwork", "resumedAtTarget", "retryClicked"),
        "network-resume": ("waitingObserved", "intentPreserved", "resumedWithoutCommand"),
        "focus": ("granted", "paused", "resumed"),
        "recreation": ("pausedBefore", "activityRecreated", "pausedAfter", "positionRestored", "resumed"),
    }[exercise]
    key = {"network-resume": "networkResume", "service-rebind": "serviceRebind"}.get(exercise, exercise)
    result = samples[0].get(key, {}) if samples else {}
    failed = [key for key in required if result.get(key) is not True]
    if exercise in ("recovery", "retry", "network-resume") and not (result.get("pausedSeedTorrents", 0) > 0 and result.get("resumedSeedTorrents") == 0):
        failed.append("seed interruption")
    if exercise in ("recovery", "retry") and result.get("resumeElapsedMs", 0) >= 40000 and not result.get("retryOfferedDuringWait"):
        failed.append("retry notice")
    return f"{exercise} failed: {', '.join(failed)}" if failed else None


def resource_summary(records, package, long_run):
    pss, app_cpu, codec_cpu = [], [], []
    mmap_pss, mmap_clean, native_pss = [], [], []
    for record in records:
        meminfo = record.get("meminfo", "")
        match = re.search(r"TOTAL PSS:\s*(\d+)", meminfo)
        if match:
            pss.append((record["elapsedSeconds"], int(match.group(1))))
        # Android's table lists PSS, private dirty, then private clean.
        mmap = re.search(r"^\s*Other mmap\s+(\d+)\s+(\d+)\s+(\d+)", meminfo, re.M)
        if mmap:
            mmap_pss.append(int(mmap.group(1)))
            mmap_clean.append(int(mmap.group(3)))
        native = re.search(r"^\s*Native Heap\s+(\d+)\s+", meminfo, re.M)
        if native:
            native_pss.append(int(native.group(1)))
        # Android top prints a header per interval. Only use the final interval.
        top = record.get("top", "").split("PID %CPU[ARGS]")[-1]
        app, codecs = 0.0, 0.0
        has_app = has_codec = False
        for line in top.splitlines():
            row = re.match(r"\s*\d+\s+([\d.]+)\s+(\S+)", line)
            if not row:
                continue
            cpu, name = float(row.group(1)), row.group(2)
            if name == package or name.startswith(package + ":"):
                app += cpu
                has_app = True
            elif re.search(r"(^|[./@_-])(codec|c2|mediaserver|swcodec)", name, re.I):
                codecs += cpu
                has_codec = True
        if has_app:
            app_cpu.append(app)
        if has_codec:
            codec_cpu.append(codecs)
    result = {"medianPssKiB": statistics.median(v for _, v in pss) if pss else None,
              "peakPssKiB": max((v for _, v in pss), default=None),
              "peakOtherMmapPssKiB": max(mmap_pss, default=None),
              "peakOtherMmapPrivateCleanKiB": max(mmap_clean, default=None),
              "peakNativeHeapPssKiB": max(native_pss, default=None),
              "medianAppCpuPercent": statistics.median(app_cpu) if app_cpu else None,
              "medianCodecCpuPercent": statistics.median(codec_cpu) if codec_cpu else None}
    if long_run:
        # Five-minute samples, excluding the initial five-minute warmup.
        first = [v for t, v in pss if 300 <= t < 1500]
        last = [v for t, v in pss if 6000 <= t <= 7200]
        start = statistics.median(first) if len(first) >= 3 else None
        end = statistics.median(last) if len(last) >= 3 else None
        limit = max(start * .10, 20 * 1024) if start is not None else None
        result["longMemory"] = {"first20MinMedianKiB": start, "last20MinMedianKiB": end,
            "allowedGrowthKiB": limit, "needsInvestigation": end - start > limit
            if start is not None and end is not None else None}
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--adb", default=os.environ.get("ADB", "adb"))
    parser.add_argument("--serial", required=True)
    parser.add_argument("--allow-physical", action="store_true", help="Explicitly allow a physical reference device")
    parser.add_argument("--target", choices=PACKAGES, required=True)
    parser.add_argument("--apk", type=Path, required=True)
    parser.add_argument("--harness", type=Path, required=True)
    parser.add_argument("--fixture", type=Path, default=ROOT / "benchmarks/fixtures/plan1-h264.mp4")
    parser.add_argument("--torrent-url", default="http://127.0.0.1:49300/fixture.torrent")
    parser.add_argument("--control-url", default="http://127.0.0.1:49300")
    parser.add_argument("--reverse-port", type=int, default=49300, help="Local tracker port forwarded to the device")
    parser.add_argument("--engine", choices=["vlc"], default="vlc", help="Legacy player")
    parser.add_argument("--scenario", choices=["local", "complete", "active", "all"], default="all")
    parser.add_argument("--samples", type=int, default=20)
    parser.add_argument("--actions", type=int, default=60)
    parser.add_argument("--duration-ms", type=int, default=5000, help="Stable playback measurement window")
    parser.add_argument("--warmup-ms", type=int, default=3000, help="Playback warmup before measuring lost frames")
    parser.add_argument("--stable-samples", type=int, default=3, help="Starts per scenario used for stable playback metrics")
    parser.add_argument("--rate", type=int, default=65536, help="Active seeder upload bytes/s, 0 for unlimited")
    parser.add_argument("--connections", type=int, default=200, help="Torrent connection limit for the test")
    parser.add_argument("--timeout-ms", type=int, default=30000, help="Timeout for loading and first frame")
    parser.add_argument("--no-cold", action="store_true", help="Skip the separate first-draw launch probe")
    parser.add_argument("--long", action="store_true", help="Run a two-hour continuous playback sample")
    parser.add_argument("--cpu", action="store_true", help="Collect app and codec CPU in a separate, heavier pass")
    exercises = parser.add_mutually_exclusive_group()
    exercises.add_argument("--recovery", action="store_true", help="Interrupt the local seeder, seek, pause and resume")
    exercises.add_argument("--retry-wait", action="store_true", help="Verify retry preserves position after a stalled seek")
    exercises.add_argument("--network-resume", action="store_true", help="Verify automatic recovery after a prolonged network interruption")
    exercises.add_argument("--memory-reopen", action="store_true", help="Measure memory across two player openings in one process")
    exercises.add_argument("--service-rebind", action="store_true", help="Verify torrent service reconnection while playing")
    exercises.add_argument("--focus", action="store_true", help="Test transient audio focus loss and regain")
    exercises.add_argument("--recreate", action="store_true", help="Recreate the player while paused and verify restoration")
    parser.add_argument("--skip-install", action="store_true")
    parser.add_argument("--stage-only", action="store_true", help="Install and stage the fixture for macrobenchmarks")
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    if not args.serial.startswith("emulator-") and not args.allow_physical:
        parser.error("Use an emulator serial or explicitly allow a physical reference device")
    if args.samples < 1 or args.stable_samples < 1 or args.actions < 0 or args.duration_ms < 0 or args.warmup_ms < 0 or args.rate < 0 or args.timeout_ms < 1000:
        parser.error("Invalid sample or action count")
    if args.connections is not None and not 1 <= args.connections <= 10000:
        parser.error("Connection limit must be between 1 and 10000")
    if args.long and args.scenario == "all":
        parser.error("--long requires one explicit scenario")
    if (args.recovery or args.retry_wait or args.network_resume) and args.scenario != "active":
        parser.error("Network exercises require --scenario active")
    if args.memory_reopen and (args.scenario not in ("local", "active") or args.samples != 1 or args.actions != 0):
        parser.error("--memory-reopen requires one sample, no actions, and a local or active scenario")
    if args.service_rebind and (args.scenario != "active" or args.samples != 1 or args.actions != 0):
        parser.error("--service-rebind requires one active sample and no actions")
    if not 1 <= args.reverse_port <= 65535 or ((args.recovery or args.retry_wait or args.network_resume) and args.reverse_port != 49300):
        parser.error("Use a valid reverse port, and port 49300 for the recovery exercise")
    if args.focus and (args.recovery or args.scenario == "all"):
        parser.error("--focus requires one scenario and cannot be combined with --recovery")
    if args.recreate and args.scenario != "local":
        parser.error("--recreate requires --scenario local")
    for path in (args.apk, args.harness, args.fixture):
        if not path.is_file():
            parser.error(f"Missing file {path}")
    if not re.fullmatch(r"plan1-[A-Za-z0-9._-]+", args.fixture.name):
        parser.error("Fixture name must start with plan1-")
    args.output.mkdir(parents=True, exist_ok=True)
    device = Device(args.adb, args.serial)
    package = PACKAGES[args.target]
    if not args.skip_install:
        device.run("install", "-r", "-t", str(args.apk.resolve()), timeout=300)
        device.run("install", "-r", "-t", str(args.harness.resolve()), timeout=180)
    settings = {"connections": args.connections}
    setup, raw = device.instrument(args.target, scenario="setup", retain="true", **settings)
    if "error" in setup:
        raise RuntimeError(raw)
    if needs_fixture_stage(args.scenario, args.stage_only):
        with fixture_server(device, args.fixture) as stage_url:
            stage, raw = device.instrument(args.target, scenario="stage", name=args.fixture.name, stageUrl=stage_url)
        if "error" in stage:
            raise RuntimeError(raw)
    if args.stage_only:
        print(json.dumps(stage))
        return
    ensure_reverse(device, args.reverse_port)
    report = {"device": device.metadata(package), "apkSha256": checksum(args.apk),
              "fixtureSha256": checksum(args.fixture), "engine": args.engine, "target": args.target,
              "emulator": args.serial.startswith("emulator-"), "cpuCollection": args.cpu,
              "connectionLimit": args.connections,
              "network": f"local private seeder; active upload limit {args.rate} bytes/s", "scenarios": {}}
    scenarios = ["local", "complete", "active"] if args.scenario == "all" else [args.scenario]
    # The retained cache is populated by the real torrent engine before the complete case.
    if "complete" in scenarios:
        control(args.control_url, "paused=0&rate=0")
        warm, raw = device.instrument(args.target, scenario="torrent", source=args.torrent_url,
                                      awaitCompleteMs=120000, frameTimeoutMs=30000, loadingTimeoutMs=90000)
        (args.output / "warm-complete.txt").write_text(raw)
        snapshot = (warm.get("samples") or [{}])[0].get("snapshot", {})
        if not snapshot.get("fileSize") or snapshot.get("downloadBytes", 0) < snapshot["fileSize"]:
            report["completeWarmupError"] = warm.get("error", "Torrent did not complete")
    for scenario in scenarios:
        if scenario != "local":
            control(args.control_url, "paused=0&rate=0" if scenario != "active" else f"paused=0&rate={args.rate}")
        # Active runs must never reuse the completed warmup's retained cache.
        setup, raw = device.instrument(args.target, scenario="setup",
                                       retain="false" if scenario == "active" else "true", **settings)
        if "error" in setup:
            raise RuntimeError(raw)
        if scenario == "complete" and "completeWarmupError" in report:
            report["scenarios"][scenario] = {"error": report["completeWarmupError"]}
            continue
        samples = []
        # Cold launch is measured separately from player opening.
        if scenario == scenarios[0] and not args.long and not args.no_cold:
            launch = ("butter.droid.tv.activities.TVLaunchActivity" if args.target == "tv"
                      else "butter.droid.activities.MainActivity")
            launches = []
            for _ in range(20):
                device.shell("am", "force-stop", package)
                raw = device.shell("am", "start", "-W", "-n", package + "/" + launch)
                match = re.search(r"TotalTime:\s*(\d+)", raw)
                launches.append(int(match.group(1)) if match else None)
            report["coldLaunchFirstDrawMs"] = {"samples": launches, "p95": percentile(launches, .95)}
        duration = 7200000 if args.long else args.duration_ms
        source = "local:" + args.fixture.name if scenario == "local" else args.torrent_url
        records, stop = [], threading.Event()

        monitor_start = time.monotonic()
        upload_start = control(args.control_url, "")["uploaded"] if scenario != "local" else None
        transfer_start = time.monotonic()
        def collect():
            while not stop.is_set():
                try:
                    record = {"time": time.time(), "elapsedSeconds": time.monotonic() - monitor_start,
                        "meminfo": device.shell("dumpsys", "meminfo", package, timeout=45, check=False),
                        "cpuinfo": device.shell("dumpsys", "cpuinfo", timeout=45, check=False)}
                    if scenario == "active":
                        record["seeder"] = control(args.control_url, "")
                    if args.cpu:
                        record["top"] = device.shell("top", "-b", "-d", "1", "-n", "2", "-m", "1000",
                                                     "-o", "PID,%CPU,ARGS", timeout=45, check=False)
                    records.append(record)
                except (OSError, RuntimeError, subprocess.TimeoutExpired) as error:
                    records.append({"error": str(error)})
                stop.wait(300 if args.long else 5)

        monitor = threading.Thread(target=collect, daemon=True)
        monitor.start()
        consecutive_failures = 0
        try:
            for index in range(1 if args.long else args.samples):
                if scenario == "active":
                    source = variant_url(args.torrent_url)
                sample_start = time.monotonic()
                result, raw = device.instrument(args.target, scenario="local" if scenario == "local" else "torrent",
                    source=source, actions=args.actions if index == 0 and not args.long else 0,
                    iterations=2 if args.memory_reopen else 1, memoryReopen="true" if args.memory_reopen else "false",
                    hiddenFirst="true" if args.target == "tv" else "false",
                    exercise=("recovery" if args.recovery else "retry" if args.retry_wait else "network-resume" if args.network_resume else "service-rebind" if args.service_rebind else "focus" if args.focus else "recreate" if args.recreate else "none") if index == 0 else "none",
                    durationMs=duration if index < args.stable_samples or args.long else 0,
                    warmupMs=args.warmup_ms if index < args.stable_samples or args.long else 0,
                    frameTimeoutMs=args.timeout_ms, loadingTimeoutMs=args.timeout_ms)
                (args.output / f"{scenario}-{index:02}.txt").write_text(raw)
                new_samples = result.get("samples", [{"error": result.get("error", "No samples")}])
                samples.extend(new_samples)
                consecutive_failures = 0 if any(s.get("firstFrameMs") is not None for s in new_samples) else consecutive_failures + 1
                if args.long:
                    report["longWallSeconds"] = time.monotonic() - sample_start
                if consecutive_failures >= 2:
                    report["scenarios"][scenario] = {"error": "Stopped after two consecutive starts without a frame"}
                    break
        finally:
            stop.set()
            monitor.join(timeout=50)
            if scenario != "local":
                control(args.control_url, "paused=0&rate=0")
        (args.output / f"{scenario}-resources.json").write_text(json.dumps(records, indent=2))
        summary = summarize(samples)
        summary.update(resource_summary(records, package, args.long))
        if upload_start is not None:
            transferred = max(0, control(args.control_url, "")["uploaded"] - upload_start)
            elapsed = max(time.monotonic() - transfer_start, .001)
            summary["seedUploadedBytes"] = transferred
            summary["seedBytesPerSecond"] = transferred / elapsed
        if scenario == "active":
            peers = [r["seeder"]["peers"] for r in records if "seeder" in r]
            summary["peakSeedPeers"] = max(peers) if peers else None
            summary["runsWithIncompleteDownloadAtStart"] = sum(
                isinstance(s.get("sourceSizeAtStart"), int) and isinstance(s.get("verifiedAtStart"), int) and
                0 < s["verifiedAtStart"] < s["sourceSizeAtStart"] for s in samples)
        summary.update(video_metrics(samples))
        if args.long:
            snapshot = samples[0].get("snapshot", {})
            summary["longPlayback"] = {key: snapshot.get(key) for key in ("phase", "positionMs", "durationMs", "waitReason")}
            summary["longPlayback"]["interruption"] = samples[0].get("longInterruption")
            (args.output / "crash-log.txt").write_text(device.shell("logcat", "-d", "-b", "crash", "-t", "500", check=False))
        report["scenarios"][scenario] = {"summary": summary, "samples": samples}
        if args.long and samples[0].get("longInterruption"):
            report["scenarios"][scenario]["error"] = samples[0]["longInterruption"]
        exercise = "recovery" if args.recovery else "retry" if args.retry_wait else "network-resume" if args.network_resume else "service-rebind" if args.service_rebind else "memory-reopen" if args.memory_reopen else "focus" if args.focus else "recreation" if args.recreate else None
        if exercise:
            error = exercise_error(samples, exercise)
            if error:
                report["scenarios"][scenario]["error"] = error
        if consecutive_failures >= 2:
            report["scenarios"][scenario]["error"] = "Stopped after two consecutive starts without a frame"
        if scenario == "active" and summary["runsWithIncompleteDownloadAtStart"] != summary["runsWithFrame"]:
            report["scenarios"][scenario]["error"] = "Active transfer was not verified at every start"
        (args.output / "report.json").write_text(json.dumps(report, indent=2))
        print(scenario, json.dumps(summary), flush=True)
    print("Report:", args.output / "report.json")
    if playback_failed(report):
        raise SystemExit(1)


if __name__ == "__main__":
    main()
