#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Merge ART profile rules, combining flags and excluding benchmark-only code."""
import argparse
from pathlib import Path
import re

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("--output", type=Path, required=True)
parser.add_argument("inputs", type=Path, nargs="+")
args = parser.parse_args()
rules = {}
for path in args.inputs:
    for line in path.read_text().splitlines():
        match = re.fullmatch(r"([HSP]*)(L\S+)", line.strip())
        if not match or match[2].startswith("Lorg/popcorntime/profile/"):
            continue
        rules.setdefault(match[2], set()).update(match[1])
args.output.parent.mkdir(parents=True, exist_ok=True)
args.output.write_text("".join("".join(flag for flag in "HSP" if flag in rules[rule]) + rule + "\n"
                               for rule in sorted(rules)))
