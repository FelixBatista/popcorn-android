#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Combine disjoint scenario reports from the same APK, fixture and device."""
import argparse
import json
from pathlib import Path


def merge(reports):
    result = dict(reports[0])
    result["scenarios"] = {}
    for report in reports:
        for key in ("target", "engine", "apkSha256", "fixtureSha256", "connectionLimit", "cpuCollection"):
            if report.get(key) != result.get(key):
                raise ValueError(f"Reports differ in {key}")
        for key in ("model", "api", "abi", "build", "display"):
            if report.get("device", {}).get(key) != result.get("device", {}).get(key):
                raise ValueError(f"Reports differ in device {key}")
        if result["scenarios"].keys() & report["scenarios"].keys():
            raise ValueError("Reports contain overlapping scenarios")
        result["scenarios"].update(report["scenarios"])
        if "active" in report["scenarios"]:
            result["network"] = report["network"]
        for key in ("coldLaunchFirstDrawMs", "completeWarmupError"):
            if key in report:
                result[key] = report[key]
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("reports", nargs="+", type=Path)
    args = parser.parse_args()
    reports = [json.loads(path.read_text()) for path in args.reports]
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(merge(reports), indent=2) + "\n")


if __name__ == "__main__":
    main()
