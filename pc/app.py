#!/usr/bin/env python3
"""The one-window PC app: pick the car, the region and the USB drive, press Start."""
import json
import logging
import os
import queue
import shutil
import subprocess
import sys
import tarfile
import tempfile
import threading
import tkinter as tk
from pathlib import Path
from tkinter import messagebox, ttk

import drive_picker
import make_map_usb as kit
import prepare_usb
from prepare_usb import Stop

MAP_CODES = {"US": "USA", "ME": "MES", "KR": "KOR", "CA": "CAN", "IN": "IND", "ID": "IDN", "JP": "JPN",
             "BR": "BRA", "SG": "SGP", "RU": "RUS", "TR": "TUR"}
NO_DRIVE = "No USB drive yet: only download to this PC"
NEW = "Download now..."
QUIET = {"creationflags": subprocess.CREATE_NO_WINDOW} if os.name == "nt" else {}
log = logging.getLogger("app")


def bundled_package():
    """The car app zip: inside the .exe, or in the source tree."""
    if getattr(sys, "frozen", False):
        return Path(sys._MEIPASS) / "gen5w.regionkit.zip"
    root = Path(__file__).resolve().parent.parent
    built = root / "dist" / "gen5w.regionkit.zip"
    return built if built.is_file() else root / "releases" / "gen5w.regionkit.zip"


class QueueLog(logging.Handler):
    def __init__(self, lines):
        super().__init__()
        self.lines = lines

    def emit(self, record):
        self.lines.put(self.format(record))


class App:
    def __init__(self, root, work, drives=drive_picker.removable_drives, nudl=None,
                 settings_path=kit.SETTINGS):
        self.root, self.work, self.find_drives, self.nudl = root, work, drives, nudl
        self.settings_path = settings_path
        self.settings = {}
        if settings_path.is_file():
            try:
                self.settings = json.loads(settings_path.read_text(encoding="utf-8"))
            except ValueError:
                log.warning("ignoring damaged %s", settings_path)
        self.events, self.lines = queue.Queue(), queue.Queue()
        self.rows, self.drives, self.saved = [], [], []
        self.busy, self.process, self.cancelled, self.watched = False, None, False, None

        root.title("Gen5W region & map changer")
        frame = ttk.Frame(root, padding=14)
        frame.pack(fill="both", expand=True)
        frame.columnconfigure(1, weight=1)

        def row(number, label, widget):
            ttk.Label(frame, text=label).grid(row=number, column=0, sticky="w", pady=4, padx=(0, 10))
            widget.grid(row=number, column=1, sticky="ew", pady=4)
            return widget

        self.source = row(0, "Maps", ttk.Combobox(frame, state="readonly"))
        self.brand = row(1, "Car brand", ttk.Combobox(frame, state="readonly", values=kit.BRANDS))
        self.region = row(2, "Region you want", ttk.Combobox(
            frame, state="readonly", values=[f"{c} - {n}" for c, n in kit.REGION_NAMES.items()]))
        models = ttk.Frame(frame)
        models.columnconfigure(0, weight=1)
        self.model = ttk.Combobox(models, state="readonly", width=52)
        self.model.grid(row=0, column=0, sticky="ew")
        self.find = ttk.Button(models, text="Find car models", command=self.find_models)
        self.find.grid(row=0, column=1, padx=(6, 0))
        row(3, "Your car", models)
        usb = ttk.Frame(frame)
        usb.columnconfigure(0, weight=1)
        self.drive = ttk.Combobox(usb, state="readonly")
        self.drive.grid(row=0, column=0, sticky="ew")
        ttk.Button(usb, text="Refresh", command=self.refresh_drives).grid(row=0, column=1, padx=(6, 0))
        row(4, "USB drive", usb)

        buttons = ttk.Frame(frame)
        buttons.grid(row=5, column=0, columnspan=2, pady=8)
        self.start = ttk.Button(buttons, text="Start", command=self.on_start)
        self.start.pack(side="left", padx=4)
        self.stop = ttk.Button(buttons, text="Cancel download", command=self.cancel, state="disabled")
        self.stop.pack(side="left", padx=4)
        self.status = ttk.Label(frame, text="")
        self.status.grid(row=6, column=0, columnspan=2, sticky="w")
        self.output = tk.Text(frame, height=12, width=90, state="disabled", wrap="word")
        self.output.grid(row=7, column=0, columnspan=2, sticky="nsew")
        frame.rowconfigure(7, weight=1)

        if self.settings.get("brand") in kit.BRANDS:
            self.brand.set(self.settings["brand"])
        else:
            self.brand.current(0)
        if self.settings.get("region") in kit.REGIONS:
            self.region.current(kit.REGIONS.index(self.settings["region"]))
        for box in (self.brand, self.region):
            box.bind("<<ComboboxSelected>>", lambda _: self.clear_models())
        self.source.bind("<<ComboboxSelected>>", lambda _: self.source_changed())
        self.refresh_saved()
        self.refresh_drives()
        root.protocol("WM_DELETE_WINDOW", self.close)
        self.poll()

    # ----- the form -----

    def refresh_saved(self):
        self.saved = kit.saved_downloads(self.work)
        self.source["values"] = [NEW] + [
            f"Saved on this PC: {d['region']} {d['brand']} {d['model']} ({d['date']})" for d in self.saved]
        self.source.current(0)
        self.source_changed()

    def source_changed(self):
        state = "readonly" if self.source.current() == 0 else "disabled"
        for widget in (self.brand, self.region, self.model):
            widget["state"] = state
        self.find["state"] = "normal" if state == "readonly" else "disabled"

    def refresh_drives(self):
        self.drives = self.find_drives()
        self.drive["values"] = [drive_picker.describe(d) for d in self.drives] + [NO_DRIVE]
        # With several drives the choice must be made by hand.
        if len(self.drives) <= 1:
            self.drive.current(0)
        else:
            self.drive.set("")

    def clear_models(self):
        self.rows, self.model["values"] = [], []
        self.model.set("")

    def car_from_drive(self):
        if 0 <= self.drive.current() < len(self.drives):
            return kit.from_car_logs(Path(self.drives[self.drive.current()]["path"])).get("car")
        return None

    def show_models(self, rows):
        car = self.car_from_drive()
        # One entry per model ID; this car's models first when a log on the drive names the car.
        by_model = {}
        for r in rows:
            by_model.setdefault(r["model"], []).append(r)
        self.model_ids = sorted(by_model, key=lambda m: (car not in {r["car"] for r in by_model[m]}, m))
        self.rows = rows
        labels = []
        for m in self.model_ids:
            quoted = by_model[m][0]["line"].split('"')
            name = quoted[1] if len(quoted) > 2 else m
            codes = ", ".join(sorted({r["car"] for r in by_model[m]}))
            labels.append(f"{name}  (car code {codes}, {m})")
        self.model["values"] = labels
        self.model.set("")
        mine = [m for m in self.model_ids if car in {r["car"] for r in by_model[m]}]
        if len(mine) == 1:
            self.model.current(0)
        self.status["text"] = f"{len(self.model_ids)} models. Pick your car in the list."

    # ----- background work -----

    def in_background(self, job, done):
        self.busy, self.cancelled = True, False
        self.start["state"] = self.find["state"] = "disabled"

        def work():
            try:
                result = job()
                self.events.put((done, result))
            except (Stop, OSError, tarfile.TarError) as e:
                log.error("%s", e)
                self.events.put((self.failed, str(e)))
            except Exception as e:  # a window app has no console to show a traceback in
                log.exception("unexpected error")
                self.events.put((self.failed, repr(e)))

        threading.Thread(target=work, daemon=True).start()

    def idle(self):
        self.busy, self.watched = False, None
        self.start["state"] = "normal"
        self.stop["state"] = "disabled"
        self.find["state"] = "normal" if self.source.current() == 0 else "disabled"

    def failed(self, message):
        self.status["text"] = "Stopped."
        messagebox.showerror("Stopped", message, parent=self.root)

    def poll(self):
        while not self.lines.empty():
            self.output["state"] = "normal"
            self.output.insert("end", self.lines.get() + "\n")
            self.output.see("end")
            self.output["state"] = "disabled"
        if self.watched and self.watched.is_dir():
            size = sum(p.stat().st_size for p in self.watched.rglob("*") if p.is_file())
            self.status["text"] = f"Downloading... {size / 1e9:.2f} GB so far"
        while not self.events.empty():
            handler, value = self.events.get()
            self.idle()
            handler(value)
        self.root.after(500, self.poll)

    def get_nudl(self):
        if not self.nudl:
            if os.name != "nt":
                raise Stop("this app downloads nudl on Windows only; pass --nudl")
            self.nudl = kit.fetch_nudl(self.work / f"nudl-{kit.NUDL_VERSION}")
        return self.nudl

    def run_nudl(self, command):
        if self.cancelled:
            return 1
        self.process = subprocess.Popen(command, stdin=subprocess.DEVNULL, stdout=subprocess.PIPE,
                                        stderr=subprocess.STDOUT, text=True, errors="replace", **QUIET)
        for line in self.process.stdout:
            if line.strip():
                log.info("nudl: %s", line.strip())
        code = self.process.wait()
        if self.cancelled:
            raise Stop("cancelled; press Start again to resume the download")
        return code

    def watch(self, folder):
        self.watched = folder

    def cancel(self):
        self.cancelled = True
        if self.process and self.process.poll() is None:
            self.process.kill()

    def close(self):
        if self.busy and not messagebox.askokcancel(
                "Close?", "Work is still running. A half-written USB drive must be written again.",
                default="cancel", parent=self.root):
            return
        self.cancel()
        self.root.destroy()

    def find_models(self):
        brand, index = self.brand.get(), self.region.current()
        if index < 0:
            messagebox.showinfo("Region", "Choose the region you want first.", parent=self.root)
            return
        region = kit.REGIONS[index]
        self.status["text"] = "Getting the list of car models..."
        self.in_background(lambda: kit.list_models(self.get_nudl(), brand, region, **QUIET),
                           self.show_models)

    def on_start(self):
        saved = self.saved[self.source.current() - 1] if self.source.current() > 0 else None
        stick = None
        if 0 <= self.drive.current() < len(self.drives):
            stick = Path(self.drives[self.drive.current()]["path"])
        elif self.drive.get() != NO_DRIVE:
            messagebox.showinfo("USB drive", "Choose the USB drive.", parent=self.root)
            return
        if saved:
            brand, region, model = saved["brand"], saved["region"], saved["model"]
            cars = saved.get("cars", [])
        else:
            if not self.rows or self.model.current() < 0:
                messagebox.showinfo("Your car", "Press 'Find car models' and pick your car.", parent=self.root)
                return
            brand, region = self.brand.get(), kit.REGIONS[self.region.current()]
            model = self.model_ids[self.model.current()]
            cars = sorted({r["car"] for r in self.rows if r["model"] == model})
        if saved and not stick:
            messagebox.showinfo("USB drive", "Plug in a USB drive and press Refresh.", parent=self.root)
            return

        car = kit.from_car_logs(stick).get("car") if stick else None
        if stick:
            text = drive_picker.summary(stick, region)
            if car and cars and car not in cars:
                text += (f"\n\nWarning: these maps are for {', '.join(cars)} but your car is {car}. "
                         "The car app will refuse to install them.")
        else:
            text = f"Download the {region} maps for {model} to this PC? This is several GB."
        if not saved and shutil.disk_usage(self.work).free < 30 << 30:
            text += "\n\nWarning: this PC has less than 30 GB free; the download may not fit."
        if not messagebox.askokcancel("Confirm", text, default="cancel", parent=self.root):
            return
        if not saved:
            self.settings.update(brand=brand, region=region)
            self.settings_path.write_text(json.dumps(self.settings), encoding="utf-8")

        def job():
            if saved:
                out = saved["folder"]
                log.info("checking the saved files")
                if self.run_nudl([str(self.get_nudl()), "verify", "-d", str(out)]) != 0:
                    raise Stop("the saved download is damaged; download it again")
            else:
                out = kit.fetch_maps(self.get_nudl(), brand, region, model, self.rows, self.work,
                                     run=self.run_nudl, on_folder=self.watch, **QUIET)
                self.watched = None
            if not stick:
                return None
            handler = logging.FileHandler(stick / "gen5w-prepare.log", encoding="utf-8")
            logging.getLogger().addHandler(handler)
            try:
                log.info("writing %s; keep it plugged in", stick)
                prepare_usb.build(stick, bundled_package(), kit.map_folder(out), cars=cars,
                                  want=MAP_CODES[region])
            finally:
                logging.getLogger().removeHandler(handler)
                handler.close()
            return stick

        self.status["text"] = "Working..."
        self.in_background(job, self.finished)
        if not saved:
            self.stop["state"] = "normal"  # widgets are only touched on the window's own thread

    def finished(self, stick):
        self.refresh_saved()
        if stick:
            message = (f"The drive {stick} is ready. Eject it safely.\n\nIn the car: park, engine on, plug it in, "
                       "accept the install, open Gen5W Region Kit and press Apply.")
        else:
            message = "The maps are saved on this PC. Plug in a USB drive later and choose them under 'Maps'."
        self.status["text"] = "Done."
        messagebox.showinfo("Done", message, parent=self.root)


def start_logging(work, app_lines):
    fmt = logging.Formatter("%(asctime)s [%(levelname)s] %(message)s")
    handlers = [logging.FileHandler(work / "gen5w-maps.log", encoding="utf-8"), QueueLog(app_lines)]
    for handler in handlers:
        handler.setFormatter(fmt)
    logging.basicConfig(level=logging.INFO, handlers=handlers, force=True)


def selftest():
    """Run by the build on Windows: open the window and write a drive from made-up maps."""
    with tempfile.TemporaryDirectory() as tmp:
        tmp = Path(tmp)
        src, stick = tmp / "src", tmp / "stick"
        stick.mkdir()
        for tar, name in (("sw_backup.tar", "BIN/a"), ("navi_backup.tar1", "DATA/NATION/USA/b")):
            item = tmp / "tree" / tar / name
            item.parent.mkdir(parents=True)
            item.write_text("x")
            src.mkdir(exist_ok=True)
            with tarfile.open(src / tar, "w") as t:
                t.add(tmp / "tree" / tar, arcname=".")
        root = tk.Tk()
        app = App(root, tmp, drives=lambda: [], settings_path=tmp / "settings.json")
        root.update()
        prepare_usb.build(stick, bundled_package(), src, cars=["CN7N"], want="USA")
        assert (stick / "maps/USA/manifest.tsv").is_file()
        assert (stick / "packages/gen5w.regionkit.zip").stat().st_size > 10000
        assert app.drive.get() == NO_DRIVE
        root.destroy()


def main():
    if sys.stdout is None:  # windowed .exe
        sys.stdout = sys.stderr = open(os.devnull, "w")
    if "--selftest" in sys.argv:
        selftest()
        return
    work = Path.home() / "gen5w-maps"
    work.mkdir(parents=True, exist_ok=True)
    nudl = Path(sys.argv[sys.argv.index("--nudl") + 1]) if "--nudl" in sys.argv else None
    root = tk.Tk()
    lines = queue.Queue()
    start_logging(work, lines)
    app = App(root, work, nudl=nudl)
    app.lines = lines
    root.mainloop()


if __name__ == "__main__":
    main()
