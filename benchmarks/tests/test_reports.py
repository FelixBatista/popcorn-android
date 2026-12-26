# SPDX-License-Identifier: GPL-3.0-or-later
import sys
import tempfile
import unittest
import importlib.util
from unittest.mock import patch
from pathlib import Path
from urllib.request import urlopen
from urllib.parse import parse_qs, urlsplit

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import compare
import run

spec = importlib.util.spec_from_file_location("merge_reports", Path(__file__).resolve().parents[1] / "merge-reports.py")
merge_reports = importlib.util.module_from_spec(spec)
spec.loader.exec_module(merge_reports)


class ReportTests(unittest.TestCase):
    def test_instrumentation_has_a_timeout_for_short_and_long_runs(self):
        short = run.instrument_timeout({"scenario": "local", "durationMs": 5000, "actions": 12})
        long_run = run.instrument_timeout({"scenario": "local", "durationMs": 7200000})
        self.assertGreaterEqual(short, 120)
        self.assertLess(short, 600)
        self.assertGreater(long_run, 7200)
        self.assertEqual(run.instrument_timeout({"scenario": "stage"}), 3600)

    def test_only_local_or_explicit_staging_copies_the_fixture(self):
        self.assertTrue(run.needs_fixture_stage("local"))
        self.assertTrue(run.needs_fixture_stage("all"))
        self.assertTrue(run.needs_fixture_stage("active", stage_only=True))
        self.assertFalse(run.needs_fixture_stage("active"))
        self.assertFalse(run.needs_fixture_stage("complete"))

    def test_reverse_reuses_its_mapping_and_retries_collisions(self):
        class FakeDevice:
            def __init__(self, mappings=""):
                self.mappings = mappings
                self.attempts = 0

            def run(self, *args):
                if args == ("reverse", "--list"):
                    return self.mappings
                self.attempts += 1
                if self.attempts == 1:
                    raise RuntimeError("listener busy")
                return "49300"

        device = FakeDevice()
        with patch.object(run.time, "sleep"):
            run.ensure_reverse(device, 49300)
        self.assertEqual(device.attempts, 2)
        existing = FakeDevice("host-1 tcp:49300 tcp:49300")
        run.ensure_reverse(existing, 49300)
        self.assertEqual(existing.attempts, 0)
        with self.assertRaises(RuntimeError):
            run.ensure_reverse(FakeDevice("host-1 tcp:49300 tcp:12345"), 49300)

    def test_active_variants_are_unique_even_with_an_existing_query(self):
        a = run.variant_url("http://127.0.0.1/fixture.torrent?variant=old&test=1")
        b = run.variant_url(a)
        query = parse_qs(urlsplit(b).query)
        self.assertEqual(query["test"], ["1"])
        self.assertEqual(len(query["variant"]), 1)
        self.assertNotEqual(a, b)

    def test_fixture_server_exposes_only_the_selected_file_and_removes_reverse(self):
        class FakeDevice:
            def __init__(self):
                self.commands = []
            def run(self, *args, **kwargs):
                self.commands.append(args)
        device = FakeDevice()
        with tempfile.TemporaryDirectory() as directory:
            fixture = Path(directory) / "plan1-test.mp4"
            fixture.write_bytes(b"fixture")
            with run.fixture_server(device, fixture) as url:
                with urlopen(url, timeout=5) as response:
                    self.assertEqual(response.read(), b"fixture")
            self.assertEqual(device.commands[0][:2], ("reverse", "--no-rebind"))
            self.assertEqual(device.commands[1][:2], ("reverse", "--remove"))

    def test_percentile_and_missing_values(self):
        self.assertEqual(run.percentile([None, 1, 2, 3, 4], .95), 4)
        self.assertIsNone(run.percentile([None], .95))
        self.assertIsNone(run.summarize([])["videoLossPercent"])

    def test_ui_timing_coverage_keeps_missing_reports_separate_from_video(self):
        sample = {"snapshot": {}, "actions": [{"visualMs": 50}], "uiFrames": 90,
                  "slowUiFrames": 9, "uiMetricReportsDropped": 8, "uiMetricReportsUnavailable": 2}
        summary = run.summarize([sample])
        self.assertEqual(summary["slowUiPercent"], 10)
        self.assertEqual(summary["uiMetricReportCoveragePercent"], 90)
        self.assertIsNone(summary["videoLossPercent"])
        legacy = {key: value for key, value in sample.items() if not key.startswith("uiMetric")}
        self.assertIsNone(run.summarize([sample, legacy])["uiMetricReportCoveragePercent"])
        self.assertIsNone(run.summarize([])["uiMetricReportCoveragePercent"])

    def test_video_gate_keeps_losses_hidden_by_the_median(self):
        metrics = run.video_metrics([
            {"stableDisplayedFrames": 120, "stableLostFrames": 0},
            {"stableDisplayedFrames": 120, "stableLostFrames": 0},
            {"stableDisplayedFrames": 119, "stableLostFrames": 1},
            {"stableDisplayedFrames": -1, "stableLostFrames": 0},
        ])
        self.assertEqual(metrics["videoLossPercent"], 0)
        self.assertEqual(metrics["videoLostFrames"], 1)
        self.assertEqual(metrics["videoMetricSamples"], 3)
        self.assertGreater(metrics["videoLossMaxPercent"], 0)
        ref = {"target": "mobile", "device": {}, "scenarios": {"local": {"summary": {}}}}
        candidate = {**ref, "scenarios": {"local": {"summary": metrics}}}
        check = next(c for c in compare.compare(ref, candidate)["checks"] if "zero reported video" in c["check"])
        self.assertEqual(check["status"], "fail")
        metrics["videoLostFrames"] = 0
        check = next(c for c in compare.compare(ref, candidate)["checks"] if "zero reported video" in c["check"])
        self.assertEqual(check["status"], "pass")
        metrics["videoMetricSamples"] = 2
        check = next(c for c in compare.compare(ref, candidate)["checks"] if "zero reported video" in c["check"])
        self.assertEqual(check["status"], "unavailable")

    def test_video_gate_includes_losses_before_stable_playback(self):
        samples = [{"stableDisplayedFrames": 120, "stableLostFrames": 0,
                    "snapshot": {"lostFrames": loss}} for loss in (0, 3, 0)]
        metrics = run.video_metrics(samples)
        self.assertEqual(metrics["videoLostFrames"], 0)
        self.assertEqual(metrics["videoTotalLostFrames"], 3)
        reference = {"target": "mobile", "device": {}, "scenarios": {"local": {"summary": {}}}}
        candidate = {**reference, "scenarios": {"local": {"summary": {**metrics, "runs": 3}}}}
        def status():
            return next(c["status"] for c in compare.compare(reference, candidate)["checks"]
                        if "including startup" in c["check"])
        self.assertEqual(status(), "fail")
        candidate["scenarios"]["local"]["summary"]["videoTotalLostFrames"] = 0
        self.assertEqual(status(), "pass")
        candidate["scenarios"]["local"]["summary"]["videoTotalMetricSamples"] = 2
        self.assertEqual(status(), "unavailable")

    def test_comparison_requires_complete_ui_metric_coverage(self):
        reference = {"target": "mobile", "device": {}, "scenarios": {"local": {"summary": {}}}}
        candidate = {**reference, "scenarios": {"local": {"summary": {
            "slowUiPercent": 1, "uiMetricReportCoveragePercent": 95}}}}
        result = compare.compare(reference, candidate)
        check = next(c for c in result["checks"] if "complete UI timing" in c["check"])
        self.assertEqual(check["status"], "unavailable")
        candidate["scenarios"]["local"]["summary"]["uiMetricReportCoveragePercent"] = 100
        result = compare.compare(reference, candidate)
        check = next(c for c in result["checks"] if "complete UI timing" in c["check"])
        self.assertEqual(check["status"], "pass")

    def test_incomplete_playback_fails_the_run(self):
        def report(frames, runs):
            return {"scenarios": {"local": {"summary": {"runsWithFrame": frames, "runs": runs}}}}
        self.assertFalse(run.playback_failed(report(20, 20)))
        self.assertTrue(run.playback_failed(report(19, 20)))
        self.assertTrue(run.playback_failed({"scenarios": {"complete": {"error": "timeout"}}}))
        self.assertTrue(run.playback_failed({"scenarios": {"local": {
            "summary": {"runsWithFrame": 1, "runs": 1}, "error": "Playback stalled"}}}))
        self.assertTrue(run.playback_failed({"scenarios": {"active": {
            "summary": {"runsWithFrame": 1, "runs": 1}, "samples": [{"longInterruption": "Clock stalled"}]}}}))

    def test_exercises_require_every_behavioral_assertion(self):
        recovery = {"waitingObserved": True, "pauseConfirmed": True,
                    "pausePreservedAfterNetwork": True, "resumedAtTarget": False,
                    "pausedSeedTorrents": 1, "resumedSeedTorrents": 0}
        self.assertIn("resumedAtTarget", run.exercise_error([{"recovery": recovery}], "recovery"))
        recovery["resumedAtTarget"] = True
        self.assertIsNone(run.exercise_error([{"recovery": recovery}], "recovery"))
        self.assertIn("retryClicked", run.exercise_error([{"retry": recovery}], "retry"))
        recovery.update(retryClicked=True, resumeElapsedMs=45000, retryOfferedDuringWait=False)
        self.assertIn("retry notice", run.exercise_error([{"retry": recovery}], "retry"))
        self.assertIsNotNone(run.exercise_error([], "focus"))
        network = {"waitingObserved": True, "intentPreserved": True, "resumedWithoutCommand": True,
                   "pausedSeedTorrents": 1, "resumedSeedTorrents": 0}
        self.assertIsNotNone(run.exercise_error([], "network-resume"))
        self.assertIsNone(run.exercise_error([{"networkResume": network}], "network-resume"))
        network["resumedWithoutCommand"] = False
        self.assertIn("resumedWithoutCommand", run.exercise_error([{"networkResume": network}], "network-resume"))
        reopen = [{"firstFrameMs": 100, "memoryDuring": {"pid": 42},
                   "memoryAfterClose": {"pid": 42, "playerClosed": True}} for _ in range(2)]
        self.assertIsNone(run.exercise_error(reopen, "memory-reopen"))
        reopen[1]["memoryAfterClose"]["pid"] = 43
        self.assertIn("changed process", run.exercise_error(reopen, "memory-reopen"))
        binding = dict.fromkeys(("initiallyBound", "detached", "reconnected", "positionAdvanced"), True)
        self.assertIsNone(run.exercise_error([{"serviceRebind": binding}], "service-rebind"))
        binding["reconnected"] = False
        self.assertIn("reconnected", run.exercise_error([{"serviceRebind": binding}], "service-rebind"))

    def test_merge_requires_the_same_build_and_distinct_scenarios(self):
        first = {"target": "tv", "engine": "vlc", "apkSha256": "a", "fixtureSha256": "f",
                 "device": {"abi": "x86"}, "network": "unlimited", "scenarios": {"local": {}}}
        second = {**first, "network": "limited", "scenarios": {"active": {}}}
        merged = merge_reports.merge([first, second])
        self.assertEqual(set(merged["scenarios"]), {"local", "active"})
        self.assertEqual(merged["network"], "limited")
        with self.assertRaises(ValueError):
            merge_reports.merge([first, {**second, "apkSha256": "b"}])
        with self.assertRaises(ValueError):
            merge_reports.merge([first, first])

    def test_resource_collection_and_long_memory(self):
        records = [{"elapsedSeconds": t, "meminfo": "TOTAL PSS: 100000",
                    "top": "  PID %CPU[ARGS]\n 123 12.5 org.example\n 456 5.0 media.swcodec"}
                   for t in (300, 600, 900, 6000, 6300, 6600)]
        result = run.resource_summary(records, "org.example", True)
        self.assertEqual(result["medianAppCpuPercent"], 12.5)
        self.assertEqual(result["medianCodecCpuPercent"], 5.0)
        self.assertFalse(result["longMemory"]["needsInvestigation"])

    def test_resource_collection_separates_mapped_clean_pages_from_native_heap(self):
        records = [{"elapsedSeconds": 10, "meminfo":
                    "  Native Heap  42000  41900  0  0\n"
                    "   Other mmap  120000  100  119000  0\nTOTAL PSS: 180000"}]
        result = run.resource_summary(records, "org.example", False)
        self.assertEqual(result["peakPssKiB"], 180000)
        self.assertEqual(result["peakOtherMmapPssKiB"], 120000)
        self.assertEqual(result["peakOtherMmapPrivateCleanKiB"], 119000)
        self.assertEqual(result["peakNativeHeapPssKiB"], 42000)

    def test_comparison_does_not_promote_missing_or_different_devices(self):
        a = {"target": "tv", "fixtureSha256": "a", "device": {"abi": "x86"}, "scenarios": {}}
        b = {"target": "tv", "fixtureSha256": "b", "device": {"abi": "arm"}, "scenarios": {}}
        result = compare.compare(a, b)
        self.assertTrue(any(c["status"] == "fail" for c in result["checks"]))
        self.assertEqual(result["promotion"], "requires physical review")

    def test_comparison_detects_engine_fallback(self):
        report = {"engine": "media3", "scenarios": {"local": {"samples": [
            {"snapshot": {"engine": "Media3"}}, {"snapshot": {"engine": "VLC"}}]}}}
        self.assertEqual(compare.engine_check(report, "local", "candidate")["status"], "fail")
        report["scenarios"]["local"]["samples"].pop()
        self.assertEqual(compare.engine_check(report, "local", "candidate")["status"], "pass")
        self.assertEqual(compare.engine_check(report, "missing", "candidate")["status"], "unavailable")


if __name__ == "__main__":
    unittest.main()
