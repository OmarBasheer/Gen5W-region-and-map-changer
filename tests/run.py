#!/usr/bin/env python3
"""Tests the PC tool, then runs the Java installer against the stick it built."""
import io
import subprocess
import sys
import tarfile
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "pc"))
import prepare_usb  # noqa: E402


def make_tar(path, files):
    with tarfile.open(path, "w") as tar:
        for name, text in files.items():
            info = tarfile.TarInfo(name)
            info.size = len(text)
            tar.addfile(info, io.BytesIO(text.encode()))


with tempfile.TemporaryDirectory() as tmp:
    tmp = Path(tmp)
    src, stick = tmp / "src", tmp / "stick"
    src.mkdir()
    stick.mkdir()
    make_tar(src / "sw_backup.tar", {"BIN/new.bin": "program"})
    make_tar(src / "navi_backup.tar1", {"navi_backup/DATA/NATION/MES/new.db": "middle east maps",
                                        "navi_backup/DATA/COMMON/c.db": "common"})
    package = tmp / "p.zip"
    package.write_bytes(b"zip")
    prepare_usb.build(stick, package, src)
    assert (stick / "maps/MES/navi/DATA/NATION/MES/new.db").is_file()
    assert "# region=MES" in (stick / "maps/MES/manifest.tsv").read_text()
    assert "type=install" in (stick / "NEMESIS.data").read_text()

    make_tar(tmp / "evil.tar", {"../escape": "x"})
    try:
        prepare_usb.extract(tmp / "evil.tar", tmp / "out")
        raise AssertionError("path traversal accepted")
    except prepare_usb.Stop:
        pass
    (stick / "NEMESIS.data").write_text("[nemesis]\ntype=execute\n")
    try:
        prepare_usb.build(stick, package)
        raise AssertionError("overwrote someone else's NEMESIS.data")
    except prepare_usb.Stop:
        pass
    print("OK PC tool")

    classes = tmp / "classes"
    core = sorted((ROOT / "app/src/com/gen5w/regionkit/core").glob("*.java"))
    subprocess.run(["javac", "-nowarn", "-d", classes, *core, ROOT / "tests/java/CoreTest.java"], check=True)
    result = subprocess.run(["java", "-cp", classes, "CoreTest", stick], capture_output=True, text=True)
    print(result.stdout.splitlines()[-1] if result.returncode == 0 else result.stdout[-3000:] + result.stderr)
    sys.exit(result.returncode)
