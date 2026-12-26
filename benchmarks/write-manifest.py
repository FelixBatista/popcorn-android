#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Refresh checksums and Android metadata for locally built benchmark APKs."""
import argparse
import hashlib
import json
from pathlib import Path
import subprocess


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--aapt", default="aapt")
    parser.add_argument("--directory", type=Path, default=Path(__file__).parent / "candidate")
    args = parser.parse_args()
    artifacts = {}
    for path in sorted(args.directory.glob("*.apk")):
        digest = hashlib.sha256()
        with path.open("rb") as source:
            for block in iter(lambda: source.read(1024 * 1024), b""):
                digest.update(block)
        lines = subprocess.check_output([args.aapt, "dump", "badging", str(path)], text=True).splitlines()
        artifacts[path.name] = {"sha256": digest.hexdigest(), "bytes": path.stat().st_size}
        for key, prefix in (("package", "package:"), ("minSdk", "sdkVersion:"), ("abis", "native-code:")):
            artifacts[path.name][key] = next((line for line in lines if line.startswith(prefix)), None)
    if not artifacts:
        parser.error("No APKs found")
    source_commit = subprocess.check_output(
        ["git", "-C", str(Path(__file__).resolve().parent.parent), "rev-parse", "HEAD"], text=True
    ).strip()
    manifest = {"sourceBaseCommit": source_commit, "sourceState": "Working tree at generation time",
                "notes": "Optimized app APKs use the local debug certificate with debuggable=false. "
                         "Harness APKs are debug test artifacts. Production releases require a distribution signature.",
                "artifacts": artifacts}
    (args.directory / "manifest.json").write_text(json.dumps(manifest, indent=2) + "\n")


if __name__ == "__main__":
    main()
