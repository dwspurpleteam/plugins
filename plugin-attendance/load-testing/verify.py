"""Independent offline reconciliation of raw traces, stored JSON, PDFs and CSVs."""

import csv
import datetime as dt
import json
import re
import sys
import unicodedata
from collections import Counter, defaultdict
from pathlib import Path

import pymupdf

SEC = 10**9


def ns(timestamp):
    if timestamp is None:
        return None
    date, _, fraction = timestamp.rstrip("Z").partition(".")
    return int(dt.datetime.fromisoformat(date + "+00:00").timestamp()) * SEC + int(
        fraction.ljust(9, "0")
    )


def hms(t):
    return dt.datetime.fromtimestamp(t // SEC, dt.timezone.utc).strftime("%H:%M:%S")


def duration(t):
    seconds = t // SEC
    parts = [
        f"{v} {unit}"
        for v, unit in [(seconds // 3600, "ч"), (seconds // 60 % 60, "мин"), (seconds % 60, "с")]
        if v
    ]
    return " ".join(parts) or "0 с"


def expected(session, label=lambda x: x):
    rows = defaultdict(list)
    totals = Counter()
    for v in session["visits"]:
        u = label(v["participantId"])
        start = ns(v["joinedAt"])
        stop = ns(v["leftAt"] or session["stoppedAt"])
        assert stop >= start
        rows[u].append(
            hms(start) + "*" * v["presentAtStart"] + "–" + hms(stop) + "*" * (v["leftAt"] is None)
        )
        totals[u] += stop - start
    return {u: (", ".join(r), duration(totals[u])) for u, r in rows.items()}


def validate_export(file, rows, live=False):
    if file.suffix == ".csv":
        data = list(csv.reader(file.read_text(encoding="utf-8-sig").splitlines(), delimiter=";"))
        assert data[3] == ["Участник", "Периоды присутствия", "Общее время"] and data[1][2] == "UTC"
        entries = [r for r in data[4:] if r[1]]
        actual = {u: (periods, total) for u, periods, total in entries}
        assert len(entries) == len(actual) and actual.keys() == rows.keys(), (
            file,
            actual.keys(),
            rows.keys(),
        )
        if not live:
            assert actual == rows, (
                file,
                [(u, actual[u], rows[u]) for u in rows if actual[u] != rows[u]][:2],
            )
    else:
        with pymupdf.open(file) as pdf:
            text = unicodedata.normalize("NFKC", "\n".join(p.get_text() for p in pdf))
        assert "Посещаемость" in text and "UTC" in text
        for u, (periods, total) in rows.items():
            assert text.splitlines().count(u) == 1, (file, u)
            if not live:
                assert u + "\n" + periods.replace(", ", "\n") + "\n" + total + "\n" in text, (file, u)


def read(path):
    return json.loads(path.read_text(encoding="utf-8"))


def verify(out):
    sessions = {d["callId"]: d["session"] for d in map(read, (out / "store").glob("*.json"))}
    raw = list(csv.reader((out / "trace.csv").open()))
    assert any(r[1] == "done" for r in raw)
    seeds, sent, delivered, wire, visits, active = {}, {}, Counter(), Counter(), defaultdict(list), {}
    http = Counter()
    for r in raw:
        t, stage, op, c = r[:4]
        if op == "seed" and c != "overflow":
            assert c not in seeds
            seeds[c] = r[5]
            s = sessions[c]
            assert s["activationId"] == r[5] and not s["gaps"]
            for i in range(int(r[4])):
                u = "lecturer" if i == 0 and c.startswith("z") else f"{c}u{i:02}"
                active[c, u] = [u, ns(s["trackingSince"]), None, True, None]
                visits[c].append(active[c, u])
        if op == "send":
            eid, kind, u, t = r[4:8]
            assert eid not in sent
            sent[eid] = (c, u, int(t))
            if kind == "0":
                assert (c, u) not in active
                active[c, u] = [u, int(t), None, False, None]
                visits[c].append(active[c, u])
            else:
                if kind == "2":
                    assert ns(sessions[c]["endedAt"]) == int(t)
                for k in [(c, u)] if kind == "1" else [p for p in active if p[0] == c]:
                    v = active.pop(k)
                    v[2] = int(t)
                    v[4] = "participant_left" if kind == "1" else "call_ended"
        if op == "wire":
            wire[r[4]] += 1
        if op == "http":
            assert r[5] == ("503" if c == "overflow" else "200"), r
            http[r[4]] += 1
        assert op != "retry"
    assert sessions.keys() == seeds.keys()
    for c, s in sessions.items():
        assert s["status"] == (
            "STOPPED" if (out / "store" / "deactivations" / (seeds[c] + ".json")).exists() else "ENDED"
        )
        actual = [
            [v["participantId"], ns(v["joinedAt"]), ns(v["leftAt"]), v["presentAtStart"], v["endReason"]]
            for v in s["visits"]
        ]
        assert actual == visits[c], (c, len(actual), len(visits[c]))
    ops = Counter()
    for line in (out / "probe.tsv").read_text().splitlines():
        t, op, elapsed, value, *_ = line.split("\t")
        ops[op] += 1
        if op == "onEvent":
            eid, c, u, t = re.search(
                r"id=(.*?), type=.*?, callId=(.*?), participantId=(.*?), occurredAt=(.*?)\]", value
            ).groups()
            assert sent[eid] == (c, u, ns(t))
            delivered[eid] += 1
    assert wire == delivered == Counter(sent.keys())
    for op in ("subscribe", "close"):
        assert Counter(r[3] for r in raw if r[2] == op) == Counter(seeds.keys())
    exports = Counter()
    for fmt in ("pdf", "csv"):
        for file in out.glob("*-*." + fmt):
            c, stage, stamp, *_ = file.stem.split("-")
            live = (
                c == "warm"
                or stage == "return"
                or (stage == "mixed" and c.startswith("m") and int(stamp) < ns(sessions[c]["endedAt"]))
                or (stage.startswith("s") and c.startswith("a"))
            )
            validate_export(file, expected(sessions[c]), live)
            exports[fmt + ("_live" if live else "")] += 1
        assert http[fmt] == ops[fmt] == exports[fmt] + exports[fmt + "_live"]
    assert not re.search(
        r"\sERROR\s|Cannot save|Cannot checkpoint", (out / "server.log").read_text(encoding="utf-8")
    )
    print(
        out.name,
        len(seeds),
        len(sent),
        sum(map(len, visits.values())),
        dict(exports),
        dict(http),
        flush=True,
    )


if __name__ == "__main__":
    assert __debug__
    for name in sys.argv[1:]:
        verify(Path("data/runs") / name)
