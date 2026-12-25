"""Separate memory cgroups with a common, network-isolated loopback and PID namespace."""

import json
from pathlib import Path
import subprocess
import sys
import uuid


def docker(*args, **kwargs):
    return subprocess.run(["docker", *args], check=True, **kwargs)


def trial(name):
    target = Path("data/runs") / name
    assert not target.exists() and name.replace("_", "").isalnum()
    app = "att-limited-" + uuid.uuid4().hex[:12]
    image = "attendance-lab:limited"
    volume = app + "-results"
    base = f"data/runs/{name}"
    docker("volume", "create", volume)
    try:
        # PID 1 becomes Java after the client has created the results directory.
        docker(
            "run",
            "--name",
            app,
            "-d",
            "--memory",
            "384m",
            "--network",
            "none",
            "-v",
            volume + ":/lab/data/runs",
            "--entrypoint",
            "sh",
            image,
            "-c",
            'until test -d "$1"; do sleep 0.1; done; exec java -XX:MaxRAMPercentage=70.0 '
            '-javaagent:data/probe.jar="$1" -jar backend/build/libs/plugin-attendance.jar '
            "--server.address=127.0.0.1 --server.port=18138 --attendance.streamapi.target=127.0.0.1:19138 "
            '--attendance.streamapi.plaintext=true --attendance.reports.directory="$1"/store',
            "sh",
            base,
        )
        try:
            docker(
                "run",
                "--rm",
                "--network",
                "container:" + app,
                "--pid",
                "container:" + app,
                "--volumes-from",
                app,
                "-e",
                "LAB_SIDECAR=1",
                image,
                "load-testing/short.py",
                name,
            )
        finally:
            docker("cp", app + ":/lab/" + base, str(target.parent))
            with (target / "server.log").open("wb") as file:
                docker("logs", app, stdout=file, stderr=subprocess.STDOUT)
            state = json.loads(
                docker("inspect", "--format", "{{json .State}}", app, capture_output=True).stdout
            )
            result = {"oom": state["OOMKilled"], "running": state["Running"], "exit": state["ExitCode"]}
            if state["Running"]:
                if name.endswith("_memory"):
                    result["cgroup"] = docker("exec",app,"sh","-c",
                        "cd /sys/fs/cgroup/memory && cat memory.stat && echo failcnt && cat memory.failcnt",
                        capture_output=True).stdout.decode()
                result["peak"] = int(
                    docker(
                        "exec",
                        app,
                        "sh",
                        "-c",
                        "cat /sys/fs/cgroup/memory/memory.max_usage_in_bytes 2>/dev/null || cat /sys/fs/cgroup/memory.peak",
                        capture_output=True,
                    ).stdout
                )
            (target / "limit.json").write_text(json.dumps(result))
            print(name, result, flush=True)
        assert not result["oom"] and result["running"]
        subprocess.run([sys.executable, "load-testing/verify.py", name], check=True)
    finally:
        docker("rm", "-f", app)
        docker("volume", "rm", volume)


if __name__ == "__main__":
    assert __debug__ and docker("context", "show", capture_output=True).stdout.strip() in (
        b"default",
        b"desktop-linux",
    )
    Path("data/runs").mkdir(exist_ok=True, parents=True)
    for r in range(1, 4):
        for n in (1, 10, 50):
            trial(f"{n}_{3 * n}_0_limited_{r}")
    trial("50_150_0_memory")
