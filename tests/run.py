#!/usr/bin/env python3
"""Tests the PC tool, then runs the Java installer against the stick it built."""
import argparse
import io
import subprocess
import sys
import tarfile
import tempfile
from pathlib import Path
from unittest import mock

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
    prepare_usb.build(stick, package, src, cars=["CN7N"])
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

    import make_map_usb
    fake = tmp / "nudl-dir" / "nudl"
    fake.parent.mkdir()
    fake.write_text(f"""#!{sys.executable}
import shutil, sys
a = sys.argv[1:]
if a == ["--help"]: print("Commands: list download")
elif a[0] == "list":
    print('2024_Elantra_USA "Elantra" CN7N.USA.S5W_M.V016.001.250101')
    print('2024_Other_USA "Other" CN7N23.USA.S5W_M.V001.001.250101')
    print('2024_Cc_USA "ccNC car" CN7N.USA.ccNC.V001.001.250101')
    print('2024_PE_USA "PE" CN7NPE.USA.S5W_M.V016.001.250101')
elif a[0] == "verify": sys.exit(0)
elif a[0] == "download":
    if "2024_PE_USA" in a:
        print("Files:\\n  G5W_NAVI_APP_MES_ALL_251201_382db1a.enc\\n    CRC32: 0\\n  G5W_NAVI_ALL_MES_18_50_53_021_501_0.bin", flush=True)
        sys.exit(1)
    print("Files:\\n  sw_backup.tar\\n    CRC32: 0\\n  navi_backup.tar1", flush=True)
    out = a[a.index("-o") + 1]
    for n in ("sw_backup.tar", "navi_backup.tar1"): shutil.copy({str(src)!r} + "/" + n, out)
""")
    fake.chmod(0o755)
    stick2 = tmp / "stick2"
    stick2.mkdir()
    (stick2 / "gen5w-logs").mkdir()
    (stick2 / "gen5w-logs/a.log").write_text("x ro.build.product=CN7N.USA.0000\nx ro.product.locale.region=ME\n")
    assert make_map_usb.from_car_logs(stick2) == {"region": "ME", "car": "CN7N"}
    make_map_usb.SETTINGS = tmp / "settings.json"
    import drive_picker
    drives = lambda: [{"path": str(stick2), "label": "CAR", "fs": "exFAT", "free": 5e10, "total": 6e10}]
    args = argparse.Namespace(nudl=fake, work=tmp / "work", package=package)

    def one_step(answers):
        answers = iter(answers)
        with mock.patch("builtins.input", lambda _: next(answers)):
            make_map_usb.run(args, drive_picker.ConsoleUI(drives))

    # Download only, with no drive plugged in: nothing but the PC is written.
    plugged, drives_now = drives, []
    drives = lambda: drives_now
    one_step(["", "", "2", "2", "2024_Elantra_USA"])  # default mode (later), brand, region ME, model
    assert len(make_map_usb.saved_downloads(tmp / "work")) == 1
    assert not (stick2 / "NEMESIS.data").exists()
    # Later: write the drive from the saved copy, declining once.
    drives = plugged
    try:
        one_step(["3", "1", "1", "n"])  # mode, drive, saved download, refuse
        raise AssertionError("wrote without confirmation")
    except prepare_usb.Stop:
        assert not (stick2 / "NEMESIS.data").exists()
    one_step(["3", "1", "1", "y"])
    assert "# cars=CN7N\n" in (stick2 / "maps/MES/manifest.tsv").read_text()
    rows = make_map_usb.gen5w_models('a "A" LX2_PE.USA.S5W_M.V1\nb "B" LX2.USA.ccNC.V1\n')
    assert [(r["model"], r["car"]) for r in rows] == [("a", "LX2PE")]
    assert (stick2 / "maps/MES/manifest.tsv").is_file()
    one_step(["1", "1", "", "1", "", "", "y"])  # one-shot path: mode, drive, brand, model

    # CN7N23 is looked up as CN7N only where it has no entry of its own.
    assert make_map_usb.listed_as("CN7N23", [{"car": "CN7N"}, {"car": "CN7NPE"}]) == "CN7N"
    assert make_map_usb.listed_as("CN7N23", [{"car": "CN7N"}, {"car": "CN7N23"}]) == "CN7N23"
    assert make_map_usb.listed_as(None, []) is None
    assert make_map_usb.fits("CN7N23", ["CN7N"]) and not make_map_usb.fits("CN7N23", ["NX4"])
    assert not make_map_usb.fits("NX423", ["NX4"])
    middle_east = [{"car": c} for c in ("CN7N", "CN7NPE", "NX4", "OSEV", "OSPEEV", "OSHPE", "OSNPE", "OSPE")]
    for car, listed in (("OSNPE", "OSNPE"), ("OSNPE23", "OSNPE"), ("OSPE23", "OSPE"), ("OSPEEV23", "OSPEEV"),
                        ("OSHEV", "OSHPE"), ("CN7N23", "CN7N"), ("NX423", "NX423")):
        assert make_map_usb.listed_as(car, middle_east) == listed, car
    assert make_map_usb.fits("OSNPE", ["CN7N"]) and not make_map_usb.fits("OSNPE", ["NX4"])

    # A car with encrypted updates gets the readable maps of a related model, only if the versions agree.
    rows = make_map_usb.list_models(fake, "hyundai", "ME")
    pe = tmp / "pe"
    try:
        make_map_usb.fetch_maps(fake, "hyundai", "ME", "2024_PE_USA", rows, pe)
        raise AssertionError("used maps of an unknown version")
    except prepare_usb.Stop:
        assert make_map_usb.saved_downloads(pe) == []
    make_tar(src / "sw_backup.tar", {"navi_backup/BIN/new.bin": "program",
                                     "navi_backup/BIN/G45/Navi_Version.txt": "STD5W.MES.HMC.251201.382db1a"})
    make_tar(src / "navi_backup.tar1", {"MES.18.50.53.021.501.0.md5": "x",
                                        "navi_backup/DATA/NATION/MES/new.db": "middle east maps"})
    make_map_usb.fetch_maps(fake, "hyundai", "ME", "2024_PE_USA", rows, pe)
    saved = make_map_usb.saved_downloads(pe)
    assert [(d["model"], d["cars"]) for d in saved] == [("2024_PE_USA", ["CN7NPE"])]

    try:
        import app
    except ModuleNotFoundError as e:
        if e.name not in ("tkinter", "_tkinter"):
            raise
        print("SKIPPED download progress: this Python has no tkinter")
    else:
        listed = app.FileList()
        for line in ("Size: 0 bytes", "Files:", "  navi_backup.tar1", "    CRC32: 0C2246B8", "    Size: 400 bytes",
                     "  TarList.txt_encrypted", "    Size: 100 bytes", "  TarList.txt_encrypted.rsa", "    Size: 10 bytes"):
            listed.feed(line + "\n")
        assert listed.sizes == {"navi_backup.tar1": 400, "TarList.txt_encrypted": 100, "TarList.txt_encrypted.rsa": 10}
        part = "navi_backup__DOT__tar1.z01"
        for files, expected in (
                ({}, 0),
                ({"CAR.ver": 50, part: 90, "navi_backup__DOT__tar1.z02.nudl_download": 30}, 120),
                ({part: 200, "navi_backup.tar1.nudl_extract": 50}, 200),  # unpacking, not counted twice
                ({part: 200, "navi_backup.tar1.nudl_extract": 300}, 300),
                ({part: 200, "navi_backup.tar1": 400}, 400),  # parts not deleted yet
                ({"navi_backup.tar1": 400, "TarList.txt_encrypted": 100, "TarList.txt_encrypted.rsa": 10}, 510)):
            assert app.downloaded(files, listed.sizes) == expected, files
        print("OK download progress")

    cache = tmp / "cache"
    cache.mkdir()
    with mock.patch("urllib.request.urlopen", lambda *a, **k: io.BytesIO(b"tampered")):
        try:
            make_map_usb.fetch_nudl(cache)
            raise AssertionError("accepted a wrong checksum")
        except prepare_usb.Stop:
            assert not list(cache.iterdir())
    real = Path("/tmp/nudlrel") / make_map_usb.NUDL_ZIP
    if real.is_file():
        with mock.patch("urllib.request.urlopen", lambda *a, **k: open(real, "rb")):
            assert make_map_usb.fetch_nudl(cache).stat().st_size > 1_000_000
        print("OK pinned nudl release")
    print("OK one-step tool")

    subprocess.run([sys.executable, ROOT / "tests/reports.py"], check=True)

    classes = tmp / "classes"
    core = sorted((ROOT / "app/src/com/gen5w/regionkit/core").glob("*.java"))
    subprocess.run(["javac", "-nowarn", "-d", classes, *core, ROOT / "tests/java/CoreTest.java"], check=True)
    result = subprocess.run(["java", "-cp", classes, "CoreTest", stick], capture_output=True, text=True)
    print(result.stdout.splitlines()[-1] if result.returncode == 0 else result.stdout[-3000:] + result.stderr)
    sys.exit(result.returncode)
