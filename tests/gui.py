#!/usr/bin/env python3
"""Drives the PC app end to end with a stand-in nudl. Needs tkinter and a display (xvfb-run)."""
import shutil
import subprocess
import sys
import tarfile
import tempfile
import time
import tkinter as tk
from pathlib import Path
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parent.parent / "pc"))
import app as gui  # noqa: E402

with tempfile.TemporaryDirectory() as tmp:
    tmp = Path(tmp)
    src = tmp / "src"
    src.mkdir()
    for tar, name in (("sw_backup.tar", "BIN/a"), ("navi_backup.tar1", "DATA/NATION/USA/b")):
        item = tmp / "tree" / tar / name
        item.parent.mkdir(parents=True)
        item.write_text("x")
        with tarfile.open(src / tar, "w") as t:
            t.add(tmp / "tree" / tar, arcname=".")
    fake = tmp / "nudl"
    fake.write_text(f"""#!{sys.executable}
import shutil, sys
a = sys.argv[1:]
if a[0] == "list":
    print('2024_Elantra_USA "Elantra" CN7N.USA.S5W_M.V016.001.250101')
    print('2024_Ioniq_USA "Ioniq 5" NEEV.USA.S5W_M.V001.001.250101')
elif a[0] == "download":
    out = a[a.index("-o") + 1]
    for n in ("sw_backup.tar", "navi_backup.tar1"): shutil.copy({str(src)!r} + "/" + n, out)
""")
    fake.chmod(0o755)
    stick = tmp / "stick"
    (stick / "gen5w-logs").mkdir(parents=True)
    drives = [{"path": str(stick), "label": "CAR", "fs": "exFAT", "free": 5e10, "total": 6e10}]
    work = tmp / "work"
    work.mkdir()
    root = tk.Tk()
    app = gui.App(root, work, drives=lambda: drives, nudl=fake, settings_path=tmp / "settings.json")

    def wait():
        end = time.time() + 30
        root.update()
        while app.busy and time.time() < end:
            root.update()
            time.sleep(0.05)
        assert not app.busy

    shown = []
    with mock.patch.object(gui.messagebox, "askokcancel", lambda *a, **k: True), \
         mock.patch.object(gui.messagebox, "showinfo", lambda t, m, **k: shown.append(m)), \
         mock.patch.object(gui.messagebox, "showerror", lambda t, m, **k: shown.append("ERROR " + m)):
        app.region.current(0)  # US
        app.find_models()
        wait()
        assert len(app.model["values"]) == 2, shown
        app.model.current(0)
        if "--screenshot" in sys.argv:
            root.update()
            time.sleep(0.5)
            root.update()
            subprocess.run(["import", "-window", "root", sys.argv[-1]], check=False)
        app.on_start()
        wait()
    assert shown and "is ready" in shown[-1], shown
    assert (stick / "maps/USA/manifest.tsv").is_file()
    assert "# cars=CN7N\n" in (stick / "maps/USA/manifest.tsv").read_text()
    assert (stick / "NEMESIS.data").is_file()
    assert len(app.saved) == 1 and len(app.source["values"]) == 2

    # Report: the form opens with the car filled in and the log, as edited by the user, on the clipboard.
    (stick / "gen5w-logs/20260101-000000.log").write_text(
        "2026-01-01 00:00:00 [INFO] [probe] car code=[CN7N]\n2026-01-01 00:00:01 [INFO] [end] maps-install OK\n")
    opened = []
    with mock.patch.object(gui.messagebox, "showinfo", lambda t, m, **k: shown.append(m)), \
         mock.patch.object(gui.webbrowser, "open", lambda link: opened.append(link) or True):
        app.report_result()
        root.update()
        window = next(w for w in root.winfo_children() if isinstance(w, tk.Toplevel))
        frame = window.winfo_children()[0]
        if "--screenshot" in sys.argv:
            time.sleep(0.5)
            root.update()
            subprocess.run(["import", "-window", "root", "report-" + sys.argv[-1]], check=False)
        next(w for w in frame.winfo_children() if w.winfo_class() == "TButton").invoke()
    assert "car_code=CN7N" in opened[0] and "Ctrl+V" in shown[-1]
    assert root.clipboard_get().endswith("[INFO] [end] maps-install OK")
    root.destroy()
print("OK PC app")
