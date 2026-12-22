#!/usr/bin/env python3
"""Keep backend-unit-weights.txt honest: the class durations pick-unit-shard.py packs the unit shards by.

  unit-weights.py check <weights-file> <surefire-reports-dir>
      Prints, as Markdown for the job summary, each class that took more than twice its weight, and warns about it.
      A class is listed only when it is also SLACK seconds over, since the first class of a Spring context pays for
      the start and a class of milliseconds varies by more than twice. Never fails: a slow class is not a broken one.

  unit-weights.py write <job-log>...
      Prints a new weights file from the logs of the numbered backend shards of one run:
      gh run view <run> --job <job> --log > shard-0.log, and so on.
"""

import re
import statistics
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

SLACK = 20.0
ELAPSED = re.compile(r"Tests run: .*Time elapsed: ([0-9.,]+) s .*?-- in (\S+)")


def read_weights(path: str) -> dict[str, float]:
    weights = {}
    for line in Path(path).read_text().splitlines():
        if line.strip() and not line.startswith("#"):
            cls, seconds = line.rsplit(" ", 1)
            weights[cls] = float(seconds)
    return weights


def check(weights_file: str, reports: str) -> None:
    weights = read_weights(weights_file)
    default = statistics.median(weights.values())
    slow = []
    for report in sorted(Path(reports).glob("TEST-*.xml")):
        suite = ET.parse(report).getroot()
        cls, took = suite.get("name", report.stem[5:]), float(suite.get("time", "0").replace(",", ""))
        weight = weights.get(cls, default)
        if took > 2 * weight and took > weight + SLACK:
            slow.append((took, weight, cls, cls in weights))
    if not slow:
        return
    print("### Test classes over twice their weight\n")
    print("The unit shards are packed by `.github/ci/backend-unit-weights.txt`; refresh it with `unit-weights.py write`.\n")
    print("| Class | Took | Weight |\n|---|---|---|")
    for took, weight, cls, known in sorted(slow, reverse=True):
        print(f"| {cls} | {took:.0f} s | {weight:.1f} s{'' if known else ' (not in the file)'} |")
        print(f"::warning::{cls} took {took:.0f} s against a weight of {weight:.1f} s", file=sys.stderr)


def write(logs: list[str]) -> None:
    weights = {}
    for log in logs:
        for line in Path(log).read_text(errors="replace").splitlines():
            match = ELAPSED.search(line)
            if match:
                weights[match.group(2)] = float(match.group(1).replace(",", ""))
    if not weights:
        sys.exit("no 'Time elapsed' line in these logs")
    print("# Class durations in seconds, from the numbered backend shards of a CI run.")
    print("# Refresh with .github/ci/unit-weights.py write when a job summary lists a class over twice its weight.")
    print("# A class missing from this file weighs the median of the values below.")
    for cls in sorted(weights):
        print(f"{cls} {weights[cls]:g}")


if __name__ == "__main__":
    if len(sys.argv) == 4 and sys.argv[1] == "check":
        check(sys.argv[2], sys.argv[3])
    elif len(sys.argv) > 2 and sys.argv[1] == "write":
        write(sys.argv[2:])
    else:
        sys.exit(__doc__)
