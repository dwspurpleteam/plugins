"""Extract only lock/I/O evidence; avoid distributing a JVM recording with environment data."""

import csv
import datetime as dt
import json
import subprocess
import sys
from collections import defaultdict

from metrics import Run, runs, stats
from verify import SEC

if __name__ == "__main__":
    path = runs / sys.argv[1]
    run = Run(path)
    samples = defaultdict(list)
    target = path / "waits.csv"
    if not target.exists() or not target.stat().st_size:
        output = subprocess.check_output(
            [
                "jfr",
                "print",
                "--json",
                "--events",
                "jdk.JavaMonitorEnter,jdk.FileForce,jdk.FileWrite",
                str(path / "lab.jfr"),
            ]
        )
        with target.open("w", newline="") as f:
            writer = csv.writer(f)
            for e in json.loads(output)["recording"]["events"]:
                v = e["values"]
                start = int(dt.datetime.fromisoformat(v["startTime"]).timestamp() * SEC)
                if not run.begin <= start < run.end:
                    continue
                op = v.get("monitorClass", {}).get("name", e["type"]).rsplit("/", 1)[-1]
                duration = float(v["duration"][2:-1]) * 1000
                writer.writerow((start, op, duration))
    with target.open() as f:
        for t, op, v in csv.reader(f):
            samples[op].append(float(v))
    for k in sorted(samples, key=lambda k: -sum(samples[k]))[:12]:
        print(k, round(sum(samples[k]), 1), stats(samples[k]))
