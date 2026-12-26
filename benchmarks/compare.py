#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Compare reports from identical fixtures, devices and scenarios without promoting a player."""
import argparse
import json
from pathlib import Path


def change(before, after):
    if not isinstance(before, (int, float)) or not isinstance(after, (int, float)) or before <= 0:
        return None
    return 100 * (after - before) / before


def engine_check(report, scenario, label):
    requested = str(report.get("engine", "")).lower()
    if requested not in ("vlc", "media3"):
        return None
    samples = report.get("scenarios", {}).get(scenario, {}).get("samples", [])
    actual = [str(sample.get("snapshot", {}).get("engine", "")).lower() for sample in samples]
    status = "unavailable" if not actual or any(not name for name in actual) else (
        "pass" if all(name == requested for name in actual) else "fail")
    return {"check": f"{scenario} {label} requested engine {requested}", "status": status}


def compare(reference, candidate):
    checks, scenarios, gains = [], {}, []
    for key in ("target", "fixtureSha256"):
        if reference.get(key) != candidate.get(key):
            checks.append({"check": f"matching {key}", "status": "fail"})
    for key in ("model", "api", "abi", "build", "display"):
        if reference.get("device", {}).get(key) != candidate.get("device", {}).get(key):
            checks.append({"check": f"matching device {key}", "status": "fail"})
    if reference.get("network") != candidate.get("network"):
        checks.append({"check": "matching network condition", "status": "fail"})
    for name in sorted(set(reference.get("scenarios", {})) | set(candidate.get("scenarios", {}))):
        for report, label in ((reference, "reference"), (candidate, "candidate")):
            check = engine_check(report, name, label)
            if check is not None:
                checks.append(check)
        a = reference.get("scenarios", {}).get(name, {}).get("summary", {})
        b = candidate.get("scenarios", {}).get(name, {}).get("summary", {})
        metrics = {}
        for key in ("firstFrameP95Ms", "dataToFrameP95Ms", "visualActionP95Ms", "medianPssKiB",
                    "medianAppCpuPercent", "medianCodecCpuPercent", "videoLossPercent", "slowUiPercent",
                    "seedBytesPerSecond"):
            delta = change(a.get(key), b.get(key))
            metrics[key] = {"reference": a.get(key), "candidate": b.get(key), "changePercent": delta}
            if delta is not None and key in ("firstFrameP95Ms", "dataToFrameP95Ms", "medianAppCpuPercent", "medianCodecCpuPercent"):
                gains.append(-delta)
            if key in ("firstFrameP95Ms", "visualActionP95Ms", "medianPssKiB"):
                status = "unavailable" if delta is None else "fail" if delta > 10 else "pass"
                checks.append({"check": f"{name} {key} regression <= 10%", "status": status})
        for key, limit, inclusive in (("dataToFrameP95Ms", 3000, True), ("visualActionP95Ms", 150, True),
                                       ("slowUiPercent", 5, False)):
            value = b.get(key)
            status = "unavailable" if value is None else "pass" if (value <= limit if inclusive else value < limit) else "fail"
            checks.append({"check": f"{name} {key} target {limit}", "status": status})
        windows, lost = b.get("videoMetricSamples"), b.get("videoLostFrames")
        video_status = "unavailable" if not isinstance(windows, int) or windows < 3 or lost is None else (
            "pass" if lost == 0 else "fail")
        checks.append({"check": f"{name} zero reported video losses in at least 3 windows", "status": video_status})
        total_samples, total_lost = b.get("videoTotalMetricSamples"), b.get("videoTotalLostFrames")
        total_status = "unavailable" if (not isinstance(total_samples, int) or total_samples < 3 or
            total_samples != b.get("runs") or total_lost is None) else ("pass" if total_lost == 0 else "fail")
        checks.append({"check": f"{name} zero reported video losses including startup", "status": total_status})
        # A low slow-frame percentage cannot establish a pass when Android
        # omitted timing reports or the harness could not measure them.
        coverage = b.get("uiMetricReportCoveragePercent")
        checks.append({"check": f"{name} complete UI timing report coverage",
                       "status": "pass" if coverage == 100 else "unavailable"})
        for key, limit in (("runsWithFrame", 20), ("visualActions", 60)):
            checks.append({"check": f"{name} {key} >= {limit}",
                           "status": "pass" if b.get(key, 0) >= limit else "unavailable"})
        if (reference.get("connectionLimit") is not None and candidate.get("connectionLimit") is not None and
                reference.get("connectionLimit") != candidate.get("connectionLimit") and name == "active"):
            throughput = change(a.get("seedBytesPerSecond"), b.get("seedBytesPerSecond"))
            checks.append({"check": "connection limit transfer rate regression <= 10%",
                           "status": "unavailable" if throughput is None else "pass" if throughput >= -10 else "fail"})
        scenarios[name] = metrics
    checks.append({"check": "relevant improvement >= 15%", "status": "pass" if any(g >= 15 for g in gains) else "unavailable"})
    checks.append({"check": "physical reference and compatibility validation", "status": "unavailable"})
    return {"scenarios": scenarios, "checks": checks, "promotion": "requires physical review"}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("reference", type=Path)
    parser.add_argument("candidate", type=Path)
    args = parser.parse_args()
    print(json.dumps(compare(json.loads(args.reference.read_text()), json.loads(args.candidate.read_text())), indent=2))


if __name__ == "__main__":
    main()
