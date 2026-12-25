import json
import re
import sys
from collections import Counter
from pathlib import Path

from verify import expected, ns, read, validate_export


def reconcile(folder):
    run = read(folder / "browser.json")
    end = read(folder / "final.json")
    (doc,) = [read(f) for f in (folder / "reports").glob("*.json")]
    session = doc["session"]
    assert (
        session["status"] == end["status"] == "ENDED" and doc["callId"] == run["call"] == end["callId"]
    )
    assert not session["gaps"] and not end["present"]
    joins = {g["id"] for g in run["guests"]}
    (host,) = [v for v in session["visits"] if v["presentAtStart"]]
    assert host["joinedAt"] == session["trackingSince"]
    assert {v["participantId"] for v in session["visits"]} == joins | {host["participantId"]}
    assert len(session["visits"]) == 1 + len(joins)
    assert all(
        g["tracks"] == 0 and g["start"] <= g["joinedDOM"] < g["disconnect"] <= g["leftDOM"]
        for g in run["guests"]
    )
    assert all(x["participantId"] in joins and x["leftAt"] is not None for x in run["second"]["left"])
    rows = expected(session)
    for fmt in ("csv", "pdf"):
        validate_export(folder / ("report." + fmt), rows)
    for view in (run["first"], run["second"], end):
        by_user = {p["participantId"]: p for p in view["present"] + view["left"]}
        assert len(by_user) == len(rows)
        for v in session["visits"]:
            p = by_user[v["participantId"]]
            assert ns(p["joinedAt"]) == ns(v["joinedAt"])
            if p in view["left"]:
                assert ns(p["leftAt"]) == ns(v["leftAt"])
    events = {}
    for line in (folder / "probe.tsv").read_text().splitlines():
        if "\tonEvent\t" in line:
            eid, kind, c, u, t = re.search(
                r"id=(.*?), type=(.*?), callId=(.*?), participantId=(.*?), occurredAt=(.*?)\]", line
            ).groups()
            assert c == run["call"] and eid not in events
            events[eid] = (kind, u, ns(t))
    expected_events = [("CALL_ENDED", "", ns(session["endedAt"]))]
    for v in session["visits"]:
        u = v["participantId"]
        if u in joins:
            expected_events.append(("PARTICIPANT_JOINED", u, ns(v["joinedAt"])))
        expected_events.append(("PARTICIPANT_LEFT", u, ns(v["leftAt"])))
    assert Counter(expected_events) == Counter(events.values()), Counter(events.values()) - Counter(
        expected_events
    )
    source = folder / "webhooks.json"
    if not source.exists():
        hooks = []
        for line in (folder / "diagnostics.log").read_text(encoding="utf-8").splitlines():
            if "sent webhook" in line and "http://streamapi:19080" in line:
                r = json.loads(line[line.index("{") :])
                hooks.append(
                    {
                        k: r.get(k)
                        for k in ("event", "id", "webhookTime", "roomID", "participant", "statusCode")
                    }
                )
        source.write_text(json.dumps(hooks, indent=2))
    hooks = read(source)
    if folder.name != "dev2":
        assert all(r["roomID"] == run["call"] and r["statusCode"] == 204 for r in hooks)
        assert not any(r["event"] == "track_published" for r in hooks)
        selected = [
            r
            for r in hooks
            if r["event"] in ("participant_joined", "participant_left", "room_finished")
            and not (r["event"] == "participant_joined" and r["participant"] == host["participantId"])
        ]
        assert Counter(events.keys()) == Counter(r["id"] for r in selected)
    print(folder.name, len(rows), len(events), len(hooks))


if __name__ == "__main__":
    assert __debug__
    for name in sys.argv[1:]:
        reconcile(Path("data/platform") / name)
