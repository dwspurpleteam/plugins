"""Summarize without interpolating percentiles or averaging per-run quantiles."""

import csv
import json
import sys
from bisect import bisect_right
from collections import defaultdict
from math import ceil
from pathlib import Path

from verify import SEC, ns, read

MB = 1024**2
runs = Path("data/runs")


def stats(samples):
    if not samples:
        return []
    x = sorted(samples)
    return [len(x), *[round(x[ceil(len(x) * q / 100) - 1], 3) for q in (50, 95, 99, 100)]]


class Run:
    def __init__(self, path):
        self.name = path.name
        self.stages = {}
        self.samples = []
        self.resources = []
        self.heap = []
        self.waves = []
        self.polls = []
        self.http = []
        self.events = []
        self.subs = []
        sent, wire, mono, write_time = {}, {}, {}, {}

        def put(t, stage, op, v):
            self.samples.append((t, stage, op, v))

        with (path / "trace.csv").open() as f:
            for row in csv.reader(f):
                t, stage, op, c = row[:4]
                t = int(t)
                if op == "phase":
                    self.stages[stage] = t
                if op == "resources":
                    self.resources.append((t, stage, *map(float, row[3:])))
                if stage in ("boot", "warm", "done"):
                    continue
                if op == "send":
                    sent[row[4]] = (int(row[7]), stage, int(row[5]))
                    if len(row) > 8 and row[8]:
                        mono[row[4]] = int(row[8])
                if op == "wire":
                    wire[row[4]] = t
                    if len(row) > 5 and row[5]:
                        write_time[row[4]] = int(row[5])
                if op == "http":
                    kind = "reject" if row[5] != "200" else row[4]
                    v = float(row[6])
                    put(t, stage, kind, v)
                    self.http.append((t, stage, kind, v))
                    if kind == "poll":
                        self.polls.append((t, stage, c, row[8], v))
                if op in ("subscribe", "close"):
                    self.subs.append((t, stage, op, c))
                if op == "wave":
                    self.waves.append((int(row[-1]), stage, int(c) * int(row[5]), t))
        self.begin = next(t for k, t in self.stages.items() if k not in ("warm", "settle"))
        self.end = self.stages["done"]
        times = list(self.stages.values())
        phases = list(self.stages.keys())
        for line in (path / "probe.tsv").read_text().splitlines():
            stamp, op, elapsed, value, *tail = line.split("\t")
            t = ns(stamp)
            if op == "heap":
                self.heap.append((t, int(elapsed) / MB, int(value), int(tail[0])))
                continue
            if op == "onEvent":
                eid = value[13 : value.index(",")]
                if eid in sent:
                    start, stage, k = sent[eid]
                    if eid in mono:
                        delta = int(tail[0]) - mono[eid]
                        assert 0 <= write_time[eid] - mono[eid] <= delta - int(elapsed), eid
                        error = (t - start - delta) / 1e6
                        assert abs(error) < 1000, "Inconsistent monotonic clock origin"
                        put(start, stage, "clockDifference", error)
                        t = start + delta
                        wire[eid] = start + (write_time[eid] - mono[eid])
                    self.events.append((start, t, stage, k))
                    put(start, stage, "event", (t - start) / 1e6)
                    put(start, stage, ["join", "leave", "end"][k], (t - start) / 1e6)
                    put(start, stage, "wire", (t - wire[eid]) / 1e6)
                    put(start, stage, "enqueue", (wire[eid] - start) / 1e6)
                    put(start, stage, "callback", int(elapsed) / 1e6)
            elif self.begin <= t < self.end:
                put(t, phases[bisect_right(times, t) - 1], "java_" + op, int(elapsed) / 1e6)
        assert len(sent) == len(wire) == len(self.events), (
            self.name,
            len(sent),
            len(wire),
            len(self.events),
        )
        self.events.sort()
        self.wave_rates = []
        i = 0
        for start, stage, n, finish in self.waves:
            chunk = self.events[i : i + n]
            assert chunk[0][0] >= start and chunk[-1][0] <= finish
            rate = n * SEC / (max(e[1] for e in chunk) - start)
            self.wave_rates.append((stage, n, rate, (finish - start) / 1e6))
            i += n
        assert i == len(self.events)

    def usage(self, start=None, end=None):
        start, end = start or self.begin, end or self.end
        rows = [r for r in self.resources if start <= r[0] < end]
        heap = [r for r in self.heap if start <= r[0] < end]
        if len(rows) < 2 or not heap:
            return {}
        first, last = rows[0], rows[-1]
        seconds = (last[0] - first[0]) / SEC
        rates = [((y[4] - x[4]) * SEC / (y[0] - x[0])) for x, y in zip(rows, rows[1:])]

        def peak(i):
            return max(r[i] for r in rows)

        return dict(
            n=len(rows),
            rss=peak(2) / MB,
            threads=peak(3),
            cpu=(last[4] - first[4]) / seconds,
            cpuPeak=max(rates),
            read=(last[5] - first[5]) / MB / seconds,
            write=(last[6] - first[6]) / MB / seconds,
            tcp=peak(7),
            subs=peak(8),
            genRSS=peak(9) / MB,
            genCPU=(last[10] - first[10]) / seconds,
            files=peak(11),
            storage=peak(12) / MB,
            handles=peak(13),
            heap=max(r[1] for r in heap),
            floor=min(r[1] for r in heap),
            gc=heap[-1][2] - heap[0][2],
            gcMs=heap[-1][3] - heap[0][3],
        )


def summarize(batch, stages=None):
    series = defaultdict(list)
    for run in batch:
        for t, stage, key, v in run.samples:
            if stages is None or stage in stages:
                series[key].append(v)
    return {k: stats(v) for k, v in sorted(series.items())}


def groups(names):
    result = defaultdict(list)
    for n in names:
        case = n.rsplit("_", 1)[0] if n.split("_")[-1].isdigit() else n
        result[case].append(Run(runs / n))
    return result


def platform(names):
    series = defaultdict(list)
    for name in names:
        path = Path("data/platform") / name
        data = read(path / "browser.json")
        for g in data["guests"]:
            for key, stop, start in [
                ("connect", "connected", "start"),
                ("joinDOM", "joinedDOM", "start"),
                ("leaveDOM", "leftDOM", "disconnect"),
            ]:
                series[key].append(g[stop] - g[start])
        series["open"].append(data["activation"] * 1000)
        for fmt in ("pdf", "csv"):
            series[fmt].append(float((path / (fmt + ".ms")).read_text()))
        for line in (path / "probe.tsv").read_text().splitlines():
            stamp, op, v, *rest = line.split("\t")
            if op in ("onEvent", "csv", "pdf"):
                series["java_" + op].append(int(v) / 1e6)
    return {k: stats(v) for k, v in series.items()}


if __name__ == "__main__":
    from matrix import tests

    names = sys.argv[1:] or tests + ["linux91"]
    for key, batch in groups(names).items():
        print(key, json.dumps(summarize(batch)))
        for run in batch:
            print(run.name, {k: round(v, 3) for k, v in run.usage().items()})
    if not sys.argv[1:]:
        print("platform", platform(["e1", "e2", "e3", "e4"]))
