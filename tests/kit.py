#!/usr/bin/env python3
"""Unpacks the map kit and uses it as a user would. The .bat itself is only run on Windows."""
import os
import subprocess
import sys
import tarfile
import tempfile
from io import BytesIO
from pathlib import Path
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "tools"))
import make_kit  # noqa: E402

NUDL = """import shutil, sys
a = sys.argv[1:]
if a == ["--help"]: print("Commands: list download")
elif a[0] == "list": print('2024_Elantra_ME "Elantra" CN7N.MES.S5W_M.V016.001.250101')
elif a[0] == "download":
    print("Files:\\n  sw_backup.tar\\n  navi_backup.tar1", flush=True)
    for n in ("sw_backup.tar", "navi_backup.tar1"): shutil.copy(SRC + "/" + n, a[a.index("-o") + 1])
"""


def make_tar(path, name):
    with tarfile.open(path, "w") as tar:
        info = tarfile.TarInfo(name)
        info.size = 4
        tar.addfile(info, BytesIO(b"data"))


def run(command, text="", **options):
    result = subprocess.run(command, input=text, capture_output=True, text=True, errors="replace",
                            timeout=120, **options)
    return result.returncode, result.stdout + result.stderr


with tempfile.TemporaryDirectory(ignore_cleanup_errors=True) as tmp:
    tmp = Path(tmp)
    with ZipFile(make_kit.build(tmp / "kit.zip")) as z:
        z.extractall(tmp / "my downloads (1)")
    kit = tmp / "my downloads (1)" / "gen5w-map-kit"
    bat = (kit / "make_map_usb.bat").read_bytes()
    assert bat.count(b"\n") == bat.count(b"\r\n") > 0
    src, stick, work = tmp / "src", tmp / "stick", tmp / "work"
    src.mkdir()
    stick.mkdir()
    make_tar(src / "sw_backup.tar", "BIN/new.bin")
    make_tar(src / "navi_backup.tar1", "navi_backup/DATA/NATION/MES/new.db")

    code, out = run([sys.executable, str(kit / "pc/prepare_usb.py"), "--usb", str(stick), "--maps", str(src),
                     "--cars", "CN7N"])
    assert code == 0, out
    assert (stick / "packages/gen5w.regionkit.zip").stat().st_size > 10000
    assert "# cars=CN7N\n" in (stick / "maps/MES/manifest.tsv").read_text()
    print("OK kit writes a drive")

    if os.name != "nt":
        print("SKIPPED make_map_usb.bat: not Windows")
        sys.exit()

    (tmp / "nudl.py").write_text(f"SRC = {str(src)!r}\n" + NUDL)
    (tmp / "nudl.bat").write_text(f'@"{sys.executable}" "{tmp / "nudl.py"}" %*\n')
    home = dict(os.environ, USERPROFILE=str(tmp))
    # %* is passed on; cmd /c needs the whole line quoted once more.
    command = f'cmd /d /s /c ""{kit / "make_map_usb.bat"}" --nudl "{tmp / "nudl.bat"}" --work "{work}""'
    # No drive on the test machine: download only, brand, region already changed, ME, model, then "pause".
    code, out = run(command, "2\n\n1\n2\n2024_Elantra_ME\n\n", env=home)
    assert code == 0, out
    assert list(work.glob("*/gen5w-download.json")), out
    code, out = run(command, "2\nq\n", env=home)
    assert code != 0 and "Stopped." in out, out
    print("OK make_map_usb.bat")

    system = os.environ["SystemRoot"] + "\\System32"
    code, out = run(command, "\n", env=dict(home, PATH=system, LOCALAPPDATA=str(tmp)))
    assert code == 1 and "python.org" in out, out
    (kit / "pc/make_map_usb.py").unlink()
    code, out = run(command, "\n", env=home)
    assert code == 1 and "Extract the whole zip" in out, out
    print("OK make_map_usb.bat without Python or without its files")
