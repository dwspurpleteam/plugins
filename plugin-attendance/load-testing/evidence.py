"""Package only generated measurements. Exclude credentials, environment and full JFR dumps."""

import hashlib
import io
from pathlib import Path
import tarfile


def save():
    checksums = []
    with tarfile.open("load-testing/results.tar.xz", "w:xz", preset=5) as archive:

        def add(name, data):
            item = tarfile.TarInfo(name)
            item.size = len(data)
            archive.addfile(item, io.BytesIO(data))
            checksums.append(hashlib.sha256(data).hexdigest() + "  " + name)

        for root in ("runs", "platform"):
            for path in sorted((Path("data") / root).rglob("*")):
                if not path.is_file():
                    continue
                if root == "runs":
                    if (
                        path.suffix not in (".pdf", ".csv", ".tsv", ".json")
                        and path.name != "server.log"
                    ):
                        continue
                elif path.name not in (
                    "browser.json",
                    "final.json",
                    "webhooks.json",
                    "report.pdf",
                    "report.csv",
                    "stats.txt",
                    "probe.tsv",
                    "csv.ms",
                    "pdf.ms",
                ) and not (path.parent.name == "reports" and path.suffix == ".json"):
                    continue
                data = path.read_bytes()
                if path.name == "server.log":
                    data = data.replace(str(Path.cwd()).encode(), b"<lab>").replace(
                        Path.cwd().as_posix().encode(), b"<lab>"
                    )
                add(path.relative_to("data").as_posix(), data)
        add("SHA256SUMS", ("\n".join(checksums) + "\n").encode())


def check():
    actual = []
    with tarfile.open("load-testing/results.tar.xz", "r|xz") as archive:
        for item in archive:
            assert item.isfile() and ".." not in item.name and not item.name.startswith("/")
            data = archive.extractfile(item).read()
            if item.name == "SHA256SUMS":
                assert actual == data.decode().splitlines()
                print(len(actual), "measurements checked")
                return
            assert (
                b"Bearer " not in data
                and b"activationSecret" not in data
                and b"BEGIN PRIVATE KEY" not in data
            )
            actual.append(hashlib.sha256(data).hexdigest() + "  " + item.name)
    raise ValueError("missing checksums")


if __name__ == "__main__":
    import sys

    assert __debug__
    if sys.argv[1:] == ["pack"]:
        save()
    check()
