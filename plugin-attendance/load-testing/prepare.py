"""Run from plugin-attendance after the normal backend build."""

import subprocess
import sys
from pathlib import Path

assert Path("backend/build/libs/plugin-attendance.jar").is_file()
dst = Path("data/probe")
dst.mkdir(parents=True, exist_ok=True)
Path("data/mf").write_text("Premain-Class: Probe\n", encoding="ascii")
for cmd in [
    ["javac", "-d", dst, "load-testing/Probe.java"],
    ["jar", "cfm", "data/probe.jar", "data/mf", "-C", dst, "."],
    [
        sys.executable,
        "-m",
        "grpc_tools.protoc",
        "-Ibackend/src/test/proto/streamapi/v1",
        "--python_out=data",
        "--grpc_python_out=data",
        "events.proto",
    ],
]:
    subprocess.run(cmd, check=True)
