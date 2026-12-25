"""Local-only component driver. Run from plugin-attendance."""

import asyncio as a
import csv
import json
import os
import subprocess
import sys
import time
import uuid
from pathlib import Path

import aiohttp
import grpc
import psutil

sys.path.insert(0, str(Path("data").resolve()))
import events_pb2 as pb
import events_pb2_grpc as rpc

HOST = "127.0.0.1"
PORT = int(os.environ.get("LAB_PORT", "18138"))
BASE = f"http://{HOST}:{PORT}"
TARGET = f"{HOST}:{PORT + 1000}"
clock = time.perf_counter
now = time.time_ns
gather = a.gather
types = ["participant.joined", "participant.left", "call.ended"]
pending = set()
workers = set()


class Stream(rpc.EventServiceServicer):
    async def Subscribe(self, request, context):
        c = request.call_id
        headers = dict(context.invocation_metadata())
        assert headers["authorization"] == "Bearer local-test" and headers["x-call-id"] == c
        assert request.activation_id == commands[c]["activationId"]
        assert set(request.event_types) == set(types)
        q = streams[c] = a.Queue()
        log("subscribe", c)
        try:
            await context.send_initial_metadata(())
            while True:
                event = await q.get()
                log("wire", c, event.event_id, monotonic())
                await context.write(event)
        finally:
            if streams.get(c) is q:
                del streams[c]
            log("close", c)


def monotonic():
    # HotSpot and CPython use the same CLOCK_MONOTONIC origin on the tested Linux host.
    return time.monotonic_ns() if sys.platform == "linux" else ""


def log(*args):
    writer.writerow([now(), stage, *args])


async def request(op, c, path, body=None, expected=200, client=""):
    t = clock()
    code, data = 0, b""
    try:
        async with http.request(
            "POST" if body else "GET",
            BASE + path,
            json=body,
            timeout=aiohttp.ClientTimeout(total=30 if op in ("pdf", "csv") else 10, ceil_threshold=60),
        ) as response:
            data = await response.read()
            code = response.status
    finally:
        log("http", c, op, code, round((clock() - t) * 1000, 4), len(data), client)
    assert code == expected, (op, c, code, data[:300])
    if expected != 200:
        return data
    if op in ("pdf", "csv"):
        assert data.startswith(b"%PDF-" if op == "pdf" else b"\xef\xbb\xbf")
        with (out / f"{c}-{stage}-{now()}-{uuid.uuid4().hex}.{op}").open("xb") as f:
            f.write(data)
        return
    return json.loads(data)


def users(c):
    return ["lecturer" if c.startswith("z") and i == 0 else f"{c}u{i:02}" for i in range(30)]


async def activate(c, seed=3, expected=200):
    commands[c] = dict(
        schemaVersion="1.0",
        activationId=str(uuid.uuid4()),
        pluginId="attendance",
        pluginVersion="1.0.2",
        registryId="local",
        callId=c,
        activationSecret="local-test",
        initialContext=dict(participants=[dict(participantIdentity=u) for u in users(c)[:seed]]),
    )
    log("seed", c, seed, commands[c]["activationId"])
    reply = await request("activate", c, "/control", commands[c], expected)
    if expected == 200:
        assert reply["status"] == "TRACKING" and reply["callId"] == c and c in streams
    else:
        assert "100" in reply.decode() and c not in streams


async def stop(c):
    cmd = {
        k: v
        for k, v in commands[c].items()
        if k not in ("initialContext", "pluginVersion", "registryId")
    }
    reply = await request("stop", c, "/control", dict(cmd, operation="deactivate", requestedBy="host"))
    assert reply["status"] == "STOPPED" and reply["callId"] == c


def wave(calls, kind, indices):
    # One event-loop turn, no wait for the plugin between sends.
    start = now()
    for i in indices:
        for c in calls:
            u = users(c)[i] if kind != 2 else ""
            t = now()
            mono = monotonic()
            event = pb.SubscribeEventsResponse(
                event_id=str(t) + "-" + c + "-" + str(i),
                call_id=c,
                participant_id=u,
                type=types[kind],
                source="livekit",
                room_name=c,
            )
            event.occurred_at.FromNanoseconds(t)
            pending.add(event.event_id)
            streams[c].put_nowait(event)
            log("send", c, event.event_id, kind, u, t, mono)
    log("wave", len(calls), kind, len(indices), start)


async def snapshot(c, op="check", client=""):
    s = await request(op, c, f"/api/calls/{c}/participants", client=client)
    ids = [r["participantId"] for r in s["present"] + s["left"]]
    assert len(set(ids)) == len(ids) and set(ids) <= set(users(c))
    assert s["callId"] == c and not s["gaps"] and not s["persistencePending"]
    return s


async def verify(c, present, left, status="TRACKING"):
    limit = clock() + 60
    while True:
        s = await snapshot(c)
        actual = tuple(sorted(x["participantId"] for x in s[k]) for k in ("present", "left"))
        if actual == (sorted(present), sorted(left)) and s["status"] == status:
            log("verified", c, status, len(present), len(left))
            return
        assert clock() < limit, (c, actual, status, s)
        await a.sleep(0.08)


async def check(calls, inside, outside=(), status="TRACKING"):
    await gather(
        *(
            verify(c, [users(c)[i] for i in inside], [users(c)[i] for i in outside], status)
            for c in calls
        )
    )


async def reports(c, count=1, archive=True):
    u = users(c)[1 if c.startswith("z") else 0]
    route = f"archive/calls/{c}/report?participantId={u}&" if archive else f"calls/{c}/report?"

    async def search():
        result = await request("archive", c, "/api/archive?participantId=" + u)
        assert result["total"] == 1 and result["items"][0]["callId"] == c
        assert result["items"][0]["reportAvailable"]

    await gather(
        search(),
        *(
            request(fmt, c, "/api/" + route + "format=" + fmt)
            for _ in range(count)
            for fmt in ("pdf", "csv")
        ),
    )


async def viewer(c, i, done, delay):
    await a.sleep(delay)
    failures = 0
    while not done.is_set():
        try:
            s = await snapshot(c, "poll", i)
            delay = 2 if s["status"] == "TRACKING" else 10
            failures = 0
        except (TimeoutError, aiohttp.ClientError):
            failures += 1
            log("retry", c, i)
            delay = min(15, 2 * 2**failures)
        try:
            await a.wait_for(done.wait(), delay)
        except TimeoutError:
            pass


def watch(calls, n):
    done = a.Event()
    tasks = gather(*(viewer(calls[i % len(calls)], i, done, 2 * i / n) for i in range(n)))
    workers.add(tasks)

    async def finish():
        done.set()
        await tasks
        workers.discard(tasks)

    return finish


async def monitor(pid):
    process, gen = psutil.Process(pid), psutil.Process()
    while True:
        io = process.io_counters()
        cpu, driver = process.cpu_times(), gen.cpu_times()
        tcp = sum(x.status == "ESTABLISHED" for x in await a.to_thread(process.net_connections, "tcp"))
        files = list((out / "store").rglob("*.json"))
        log(
            "resources",
            process.memory_info().rss,
            process.num_threads(),
            cpu.user + cpu.system,
            io.read_bytes,
            io.write_bytes,
            tcp,
            len(streams),
            gen.memory_info().rss,
            driver.user + driver.system,
            len(files),
            sum(f.stat().st_size for f in files if f.exists()),
            process.num_handles() if os.name == "nt" else process.num_fds(),
        )
        raw.flush()
        await a.sleep(2)


def phase(label):
    global stage
    stage = label
    log("phase", label)
    raw.flush()
    print(time.strftime("%H:%M:%S"), label, flush=True)


async def wait_until(t):
    await a.sleep(max(0, t - clock()))


async def warm():
    phase("warm")
    await activate("warm", 30)
    for _ in range(2):
        wave(["warm"], 1, range(30))
        await check(["warm"], [], range(30))
        wave(["warm"], 0, range(30))
        await check(["warm"], range(30))
        await reports("warm")
    await stop("warm")
    await a.sleep(1)


async def soak(minutes):
    phase("s0")
    fixed = [f"a{i}" for i in range(5)]
    await gather(*(activate(c, 30) for c in fixed))
    await check(fixed, range(30))
    finish = watch(fixed, 30)
    start = clock()
    for k in range(minutes):
        phase(f"s{k + 1}")
        rooms = [f"b{k}x{i}" for i in range(5)]
        await gather(*(activate(c) for c in rooms))
        await check(rooms, range(3))
        wave(rooms, 0, range(3, 30))
        await check(rooms, range(30))
        close = watch(rooms, 15)
        await wait_until(start + k * 60 + 12)
        ids = [(2 * k) % 30, (2 * k + 1) % 30]
        rest = sorted(set(range(30)) - set(ids))
        wave(fixed + rooms, 1, ids)
        await gather(check(fixed + rooms, rest, ids), reports(fixed[k % 5], 2, False))
        await wait_until(start + k * 60 + 24)
        wave(fixed + rooms, 0, ids)
        await check(fixed + rooms, range(30))
        await wait_until(start + k * 60 + 42)
        wave(rooms[:3], 1, range(30))
        await check(rooms[:3], [], range(30))
        await close()
        wave(rooms[:3], 2, [0])
        await gather(check(rooms[:3], [], range(30), "ENDED"), *(stop(c) for c in rooms[3:]))
        await check(rooms[3:], range(30), [], "STOPPED")
        await gather(*(reports(c) for c in rooms))
        await wait_until(start + (k + 1) * 60)
    await finish()
    phase("final")
    wave(fixed, 2, [0])
    await check(fixed, [], range(30), "ENDED")
    await gather(*(reports(c) for c in fixed))
    phase("idle")
    await a.sleep(95)
    assert not streams
    await reports(fixed[0])


async def run(name, scenario, *args):
    global out, raw, writer, http, streams, commands, stage
    out = Path("data/runs") / name
    pending.clear()
    out.mkdir(parents=True)
    streams, commands, stage = {}, {}, "boot"
    server = grpc.aio.server()
    rpc.add_EventServiceServicer_to_server(Stream(), server)
    assert server.add_insecure_port(TARGET) == PORT + 1000
    await server.start()
    with (out / "trace.csv").open("w", newline="") as raw, (out / "server.log").open("wb") as logs:
        writer = csv.writer(raw)
        profile = ["-XX:StartFlightRecording=name=lab,settings=profile"] if name.endswith("_jfr") else []
        external = os.environ.get("LAB_SIDECAR") == "1"
        proc = (
            None
            if external
            else subprocess.Popen(
                [
                    "java",
                    "-Xms256m",
                    "-Xmx1024m",
                    *profile,
                    f"-javaagent:data/probe.jar={out}",
                    "-jar",
                    "backend/build/libs/plugin-attendance.jar",
                    "--server.address=" + HOST,
                    f"--server.port={PORT}",
                    "--attendance.streamapi.target=" + TARGET,
                    "--attendance.streamapi.plaintext=true",
                    f"--attendance.reports.directory={out}/store",
                ],
                stdout=logs,
                stderr=subprocess.STDOUT,
            )
        )
        try:
            async with aiohttp.ClientSession(connector=aiohttp.TCPConnector(limit=0)) as http:
                for _ in range(120):
                    assert external or proc.poll() is None, "see server.log"
                    try:
                        async with http.get(BASE + "/api/info") as res:
                            assert TARGET in await res.text()
                            break
                    except aiohttp.ClientError:
                        await a.sleep(0.25)
                else:
                    raise TimeoutError("boot")
                task = a.create_task(monitor(1 if external else proc.pid))
                workers.add(task)
                await warm()
                await scenario(*args)
                phase("done")
                if profile:
                    await a.to_thread(
                        subprocess.run,
                        ["jcmd", str(proc.pid), "JFR.dump", "name=lab", f"filename={out}/lab.jfr"],
                        check=True,
                    )
                await a.sleep(3)
                task.cancel()
                await gather(task, return_exceptions=True)
                if not task.cancelled():
                    task.result()
        finally:
            for worker in workers:
                worker.cancel()
            await gather(*workers, return_exceptions=True)
            workers.clear()
            if proc is not None:
                proc.terminate()
                proc.wait()
            await server.stop(0)


if __name__ == "__main__":
    assert __debug__, "checks require assertions"
    if os.name == "nt":
        import ctypes

        ctypes.windll.kernel32.SetThreadExecutionState(0x80000001)
    a.run(run(sys.argv[1], soak, int(sys.argv[2])))
