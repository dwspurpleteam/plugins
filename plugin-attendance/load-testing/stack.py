"""Disposable Docker topology. All commands are scoped to a random Compose project."""

import json
import secrets
import shutil
import subprocess
import sys
import tempfile
import time
import uuid
from pathlib import Path

import yaml

root = Path.cwd()
url = "https://127.0.0.1:18468"
jre = "eclipse-temurin:25-jre"
gh = "ghcr.io/dwspurpleteam/"
project = "att" + uuid.uuid4().hex[:10]


def cmd(*args, **kw):
    return subprocess.run(args, check=True, text=True, **kw)


def compose(*args, **kw):
    return cmd("docker", "compose", "-f", tmp / "compose.json", "-p", project, *args, **kw)


def setup(config, client):
    global key
    pw, key, secret, manager, nats = (secrets.token_urlsafe(36) for _ in range(5))
    openssl = shutil.which("openssl") or Path(shutil.which("git")).parents[1] / "usr/bin/openssl.exe"
    (tmp / "cert.cnf").write_text("""[req]
prompt=no
distinguished_name=dn
x509_extensions=ext
[dn]
CN=attendance.test
[ext]
subjectAltName=DNS:attendance.test,IP:127.0.0.1
basicConstraints=CA:TRUE
""")
    cmd(
        openssl,
        "req",
        "-newkey",
        "rsa:2048",
        "-nodes",
        "-x509",
        "-days",
        "1",
        "-config",
        tmp / "cert.cnf",
        "-keyout",
        tmp / "server.key",
        "-out",
        tmp / "server.crt",
        stderr=subprocess.DEVNULL,
    )
    cmd(
        "keytool",
        "-importcert",
        "-noprompt",
        "-alias",
        "lab",
        "-file",
        tmp / "server.crt",
        "-keystore",
        tmp / "ca.p12",
        "-storetype",
        "PKCS12",
        "-storepass",
        "changeit",
    )
    (tmp / "init.sql").write_text("CREATE DATABASE plugin_registry;\nCREATE DATABASE plugin_manager;\n")
    (tmp / "nginx.conf").write_text("""events {worker_connections 2048;}
http {
    access_log off;
    server {
        listen 443 ssl;
        ssl_certificate /lab/server.crt;
        ssl_certificate_key /lab/server.key;
        location /meet/ { proxy_pass http://meet:6080; proxy_set_header Host $http_host; }
        location /v1/plugins { proxy_pass http://registry:8080; }
        location /apps/plugin-attendance/ { proxy_pass http://attendance:8081/; }
        location /livekit/ {
            proxy_pass http://openvidu:7880/;
            proxy_http_version 1.1;
            proxy_set_header Upgrade $http_upgrade;
            proxy_set_header Connection "upgrade";
        }
        location /driver { default_type text/html; return 200 '<html>driver</html>'; }
        location / { return 404; }
    }
}""")
    stream = yaml.safe_load(config.read_text(encoding="utf-8"))
    stream["plugin_manager"]["address"] = "pluginmanager:9000"
    stream["grpc"]["address"] = "0.0.0.0:19090"
    stream["http"]["address"] = "0.0.0.0:19080"
    stream["livekit"].update(url="ws://openvidu:7880", api_key="lab", api_secret=secret)
    stream["nats"].update(url="nats://nats:4222", password=nats)
    (tmp / "stream.yaml").write_text(yaml.safe_dump(stream))
    (tmp / "live.yaml").write_text(
        yaml.safe_dump(
            dict(
                port=7880,
                keys={"lab": secret},
                room=dict(departure_timeout=4),
                rtc=dict(node_ip="127.0.0.1", use_external_ip=False, tcp_port=7881, udp_port=7882),
                webhook=dict(
                    api_key="lab",
                    urls=["http://meet:6080/livekit/webhook", "http://streamapi:19080/webhooks/livekit"],
                ),
            )
        )
    )
    (tmp / "nats.conf").write_text(
        'port:4222\nauthorization {user:streamapi,password:"'
        + nats
        + '"}\njetstream {store_dir:/data,max_file_store:67108864}\n'
    )
    services = {}

    def add(name, image, env=None, files=None, **params):
        services[name] = dict(
            image=image,
            environment=env or {},
            volumes=[f"{(tmp / src).as_posix()}:{dest}:ro" for src, dest in (files or {}).items()],
            **params,
        )

    add(
        "postgres",
        "postgres:17.7-alpine",
        dict(POSTGRES_PASSWORD=pw),
        {"init.sql": "/docker-entrypoint-initdb.d/init.sql"},
    )
    add("redis", "redis:7-alpine")
    add("mongo", "mongo:8")
    add(
        "minio",
        "openvidu/minio:RELEASE.2026-09-22T19-25-18Z-r0",
        dict(
            MINIO_ROOT_USER="labadmin",
            MINIO_ROOT_PASSWORD=pw,
            MINIO_DEFAULT_BUCKETS="openvidu-appdata",
            MINIO_BROWSER="off",
            MINIO_UPDATE="off",
        ),
    )
    add(
        "nats",
        "nats:2.15.1-alpine",
        files={"nats.conf": "/nats.conf"},
        command=["--config", "/nats.conf"],
    )
    add(
        "registry",
        gh + "pluginregistry:e70178151379e010d970d21a882c207998bdad10",
        dict(
            DB_URL="jdbc:postgresql://postgres:5432/plugin_registry",
            DB_USERNAME="postgres",
            DB_PASSWORD=pw,
        ),
    )
    add(
        "pluginmanager",
        gh + "pluginmanager:612e028c43dcb23dad85f1f470306d19565dd0b9",
        dict(
            DB_HOST="postgres",
            DB_NAME="plugin_manager",
            DB_USERNAME="postgres",
            DB_PASSWORD=pw,
            DB_MIGRATION_USERNAME="postgres",
            DB_MIGRATION_PASSWORD=pw,
            REDIS_URL="redis://redis:6379",
            QUARKUS_REDIS_HOSTS="redis://redis:6379",
            PLUGIN_MANAGER_ACTIVATION_SECRET_KEY=manager,
            PLUGIN_MANAGER_REGISTRIES_LOCAL_URL="http://registry:8080",
            PLUGIN_MANAGER_WORKER_POLL_INTERVAL="PT5S",
            JAVA_TOOL_OPTIONS="-Djavax.net.ssl.trustStore=/ca.p12 -Djavax.net.ssl.trustStorePassword=changeit",
        ),
        {"ca.p12": "/ca.p12"},
    )
    add(
        "openvidu",
        gh + "openvidu:f08b8d3a05826af75d5ce2182127d41b62a0baaa",
        files={"live.yaml": "/config.yaml"},
        command=["--config", "/config.yaml"],
        ports=["127.0.0.1:7881:7881", "127.0.0.1:7882:7882/udp"],
    )
    add(
        "streamapi",
        gh + "streamapi:06fae98daa073fc72dc5202d8d37ba08036f7aaa",
        files={"stream.yaml": "/config.yaml"},
        command=["-config", "/config.yaml"],
    )
    add(
        "meet",
        gh + "meet:2f67481614b807551508cb596e8146332f9115ea",
        dict(
            SERVER_PORT="6080",
            MEET_BASE_PATH="/meet",
            MEET_BASE_URL=url,
            MEET_INITIAL_ADMIN_USER="labadmin",
            MEET_INITIAL_ADMIN_PASSWORD=pw,
            MEET_INITIAL_API_KEY=key,
            MEET_MONGO_URI="mongodb://mongo:27017",
            MEET_MONGO_DB_NAME="lab",
            MEET_REDIS_HOST="redis",
            MEET_REDIS_PASSWORD="",
            MEET_PLUGIN_MANAGER_URL="http://pluginmanager:8080",
            MEET_PLUGIN_ACTIVATION_MOCK="false",
            LIVEKIT_URL=url.replace("https:", "wss:") + "/livekit",
            LIVEKIT_URL_PRIVATE="ws://openvidu:7880",
            LIVEKIT_API_KEY="lab",
            LIVEKIT_API_SECRET=secret,
            MEET_S3_SERVICE_ENDPOINT="http://minio:9000",
            MEET_S3_ACCESS_KEY="labadmin",
            MEET_S3_SECRET_KEY=pw,
            MEET_S3_BUCKET="openvidu-appdata",
            MEET_AWS_REGION="us-east-1",
            MEET_S3_WITH_PATH_STYLE_ACCESS="true",
            MEET_INITIAL_WEBHOOK_ENABLED="false",
            MEET_CAPTIONS_ENABLED="false",
        ),
    )
    add(
        "attendance",
        jre,
        dict(
            JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=70.0",
            ATTENDANCE_STREAMAPI_TARGET="streamapi:19090",
            ATTENDANCE_STREAMAPI_PLAINTEXT="true",
            ATTENDANCE_REPORTS_DIRECTORY="/reports",
        ),
        {
            root / "backend/build/libs/plugin-attendance.jar": "/app.jar",
            root / "data/probe.jar": "/probe.jar",
        },
        mem_limit="384m",
        command=["java", "-javaagent:/probe.jar=/tmp", "-jar", "/app.jar"],
    )
    add(
        "gateway",
        "nginx:1.28.2-alpine",
        files={
            "nginx.conf": "/etc/nginx/nginx.conf",
            "server.crt": "/lab/server.crt",
            "server.key": "/lab/server.key",
        },
        ports=["127.0.0.1:18468:443"],
        networks={"default": {"aliases": ["attendance.test"]}},
    )
    (tmp / "compose.json").write_text(json.dumps(dict(services=services)))


def register():
    manifest = json.loads(next(Path("manifests").glob("*1.0.2*.json")).read_text(encoding="utf-8"))
    manifest["frontend"]["url-web"] = url + "/apps/plugin-attendance/"
    for name, path in [("health-url", "actuator/health"), ("control-url", "control")]:
        manifest["backend"][name] = "https://attendance.test/apps/plugin-attendance/" + path
    for route, data in [
        ("", dict(id="attendance", name=manifest["name"], description=manifest["description"])),
        ("/attendance/versions", manifest),
    ]:
        script = """let r=await fetch('http://registry:8080/v1/plugins%s',{method:'POST',
          headers:{'content-type':'application/json'},body:JSON.stringify(%s)});
          if(r.status!==201)throw Error(await r.text())""" % (route, json.dumps(data))
        compose("exec", "-T", "meet", "node", "--input-type=module", "-e", script)


def start():
    compose("up", "-d", "postgres", "redis", "nats", "minio", "mongo")
    for _ in range(60):
        try:
            compose(
                "exec",
                "-T",
                "postgres",
                "pg_isready",
                "-h",
                "127.0.0.1",
                "-U",
                "postgres",
                capture_output=True,
            )
            compose(
                "exec",
                "-T",
                "minio",
                "curl",
                "-fsS",
                "http://localhost:9000/minio/health/live",
                capture_output=True,
            )
            break
        except subprocess.CalledProcessError:
            time.sleep(1)
    compose("up", "-d")
    time.sleep(15)
    compose("ps", "-a", "--format", "{{.Service}} {{.State}}")
    register()


if __name__ == "__main__":
    assert __debug__ and subprocess.check_output(["docker", "context", "show"]).strip() in (
        b"default",
        b"desktop-linux",
    )
    from browser import scenario

    out = Path("data/platform") / sys.argv[1]
    out.mkdir(parents=True)
    with tempfile.TemporaryDirectory() as folder:
        tmp = Path(folder)
        setup(Path(sys.argv[2]), Path(sys.argv[3]))
        try:
            start()
            compose(
                "exec",
                "-T",
                "-d",
                "attendance",
                "sh",
                "-c",
                """while true; do
              echo $(date +%s%N) $(cat /sys/fs/cgroup/memory.current 2>/dev/null || cat /sys/fs/cgroup/memory/memory.usage_in_bytes) \
              $(awk '/usage_usec/{print $2}' /sys/fs/cgroup/cpu.stat 2>/dev/null || echo $(($(cat /sys/fs/cgroup/cpuacct/cpuacct.usage)/1000))) \
              $(awk '/Threads/{print $2}' /proc/1/status) \
              $(awk '$4=="01"{n++}END{print n+0}' /proc/net/tcp /proc/net/tcp6) \
              $(awk '/read_bytes|write_bytes/{print $2}' /proc/1/io) >> /tmp/stats.txt
              sleep 1
            done""",
            )
            scenario(url, key, Path(sys.argv[3]), out, int(sys.argv[4]))
        finally:
            time.sleep(2)
            for path in ("/tmp/probe.tsv", "/reports", "/tmp/stats.txt"):
                try:
                    compose("cp", "attendance:" + path, str(out))
                except subprocess.CalledProcessError:
                    print("Unavailable", path)
            with (out / "diagnostics.log").open("w", encoding="utf-8") as logs:
                compose(
                    "logs",
                    "--no-color",
                    "attendance",
                    "openvidu",
                    "pluginmanager",
                    "streamapi",
                    stdout=logs,
                )
            compose("down", "-v", "--timeout", "4")
