"""Short runs in independent JVMs. Main matrix, matched pairs, history and limit."""

import asyncio as a
import sys

import bench as b

all_ids = range(30)


async def settled(calls, inside, outside=(), status="TRACKING"):
    """Wait for a complete wave via the test probe before sending a single roster check."""
    deadline = b.clock() + 60
    with (b.out / "probe.tsv").open() as source:
        rest = ""
        while True:
            # A Java flush can span several writes. Keep any incomplete record until the newline.
            *lines, rest = (rest + source.read()).split("\n")
            for line in lines:
                if "\tonEvent\t" in line:
                    b.pending.discard(line.split("CallEvent[id=")[1].split(",")[0])
            if not b.pending:
                break
            assert b.clock() < deadline, (len(b.pending), sorted(b.pending)[:3])
            await a.sleep(0.05)
    await b.check(calls, inside, outside, status)


async def profile(n, viewers, downloads):
    calls = [f"r{i}" for i in range(n)]
    b.phase("start")
    await b.gather(*(b.activate(c, 0) for c in calls))
    await b.check(calls, [])
    b.phase("burst")
    end = b.watch(calls, viewers)
    t = b.clock()
    b.wave(calls, 0, all_ids)
    await settled(calls, all_ids)
    await b.wait_until(t + 2.5)
    b.phase("leave")
    b.wave(calls, 1, all_ids)
    await settled(calls, [], all_ids)
    await a.sleep(1)
    b.phase("return")
    b.wave(calls, 0, all_ids)
    if downloads:
        await b.gather(settled(calls, all_ids), *(b.reports(c, 2, False) for c in calls[:5]))
    else:
        await settled(calls, all_ids)
    await b.wait_until(t + 9)
    await a.sleep(1)
    await end()
    b.phase("end")
    b.wave(calls, 2, [0])
    await settled(calls, [], all_ids, "ENDED")
    b.phase("export")
    for start in range(0, n, 5):
        await b.gather(*(b.reports(c, 2) for c in calls[start : start + 5]))
    await a.sleep(0.5)
    assert not b.streams


async def mixed():
    b.phase("mixed")
    calls = [f"m{i}" for i in range(10)]
    await b.gather(*(b.activate(c, 30) for c in calls))
    end = b.watch(calls, 60)
    for k in range(6):
        group = [f"t{k}x{i}" for i in range(4)]

        async def change():
            await b.gather(*(b.activate(c, 30) for c in group))
            await b.check(group, all_ids)
            b.wave(group[:2], 2, [0])
            await b.gather(b.check(group[:2], [], all_ids, "ENDED"), *(b.stop(c) for c in group[2:]))
            await b.check(group[2:], all_ids, [], "STOPPED")
            await b.gather(*(b.reports(c) for c in group))

        async def churn():
            b.wave(calls, 1, range(10))
            await b.check(calls, range(10, 30), range(10))
            b.wave(calls, 0, range(10))
            await b.check(calls, all_ids)

        await b.gather(change(), churn(), *(b.reports(c, 2, False) for c in calls[:3]))
        await a.sleep(2)
    await end()
    b.wave(calls, 2, [0])
    await b.check(calls, [], all_ids, "ENDED")
    await b.gather(*(b.reports(c) for c in calls))


async def history():
    for rounds in (1, 10, 40):
        b.phase("h" + str(rounds))
        c = "d" + str(rounds)
        await b.activate(c, 0)
        for k in range(rounds):
            b.wave([c], 0, all_ids)
            await b.check([c], all_ids)
            b.wave([c], 1, all_ids)
            await b.check([c], [], all_ids)
        b.wave([c], 2, [0])
        await b.check([c], [], all_ids, "ENDED")
        for _ in range(3):
            await b.reports(c, 4)


async def archive():
    calls = []
    for n in (10, 80, 150, 220):
        b.phase("seed" + str(n))
        batch = [f"z{i}" for i in range(len(calls), n)]
        for i in range(0, len(batch), 10):
            part = batch[i : i + 10]
            await b.gather(*(b.activate(c, 30) for c in part))
            await b.check(part, all_ids)
            await b.gather(*(b.stop(c) for c in part))
        calls.extend(batch)
        b.phase("pages" + str(n))

        async def search(i):
            result = await b.request(
                "page", "lecturer", f"/api/archive?participantId=lecturer&page={i + 1}"
            )
            assert result["total"] == n and result["totalPages"] == (n + 19) // 20
            assert all(
                x["participantCount"] == 30 and x["status"] == "STOPPED" and x["reportAvailable"]
                for x in result["items"]
            )
            return [x["callId"] for x in result["items"]]

        for _ in range(10):
            pages = await b.gather(*(search(p) for p in range((n + 19) // 20)))
            assert sorted(c for page in pages for c in page) == sorted(calls)
        await b.gather(*(b.reports(c) for c in (calls[0], calls[-1])))
        if n in (80, 150):
            await a.sleep(32)
    assert not b.streams


async def stress():
    # The warm-up tracker occupies a slot until the first cleanup.
    b.phase("settle")
    await a.sleep(32)
    calls = []
    for n in (10, 30, 60, 90, 100):
        b.phase("limit" + str(n))
        batch = [f"l{i}" for i in range(len(calls), n)]
        await b.gather(*(b.activate(c, 30) for c in batch))
        calls.extend(batch)
        await b.check(calls, all_ids)
        end = b.watch(calls, 3 * n)
        b.wave(calls, 1, range(5))
        await settled(calls, range(5, 30), range(5))
        b.wave(calls, 0, range(5))
        await settled(calls, all_ids)
        await a.sleep(4)
        await end()
        assert len(b.streams) == n
    b.phase("overflow")
    await b.activate("overflow", 0, 503)
    await b.check(calls, all_ids)
    b.phase("release")
    await b.gather(*(b.stop(c) for c in calls))
    await a.sleep(0.5)
    assert not b.streams
    await a.sleep(32)
    b.phase("recovery")
    await b.activate("after", 0)
    b.wave(["after"], 0, all_ids)
    await b.check(["after"], all_ids)
    b.wave(["after"], 2, [0])
    await b.check(["after"], [], all_ids, "ENDED")
    await b.reports("after")


if __name__ == "__main__":
    assert __debug__
    for name in sys.argv[1:]:
        kind = name.split("_")[0]
        if kind in ("stress", "history", "mixed", "archive"):
            a.run(b.run(name, globals()[kind]))
        else:
            n, viewers, downloads = map(int, name.split("_")[:3])
            a.run(b.run(name, profile, n, viewers, downloads))
