#!/usr/bin/env python3
"""Downloads map data with the nudl command line tool and builds the Region Kit USB drive."""
import argparse
import hashlib
import json
import logging
import os
import re
import shutil
import subprocess
import sys
import time
import urllib.request
import zipfile
from pathlib import Path

import drive_picker
import prepare_usb
from prepare_usb import Stop, ask

REGION_NAMES = {"US": "United States", "ME": "Middle East", "KR": "Korea", "CA": "Canada", "IN": "India",
                "ID": "Indonesia", "JP": "Japan", "BR": "Brazil", "SG": "Singapore", "RU": "Russia",
                "TR": "Turkey"}
REGIONS = tuple(REGION_NAMES)
BRANDS = ("hyundai", "kia", "genesis")
SETTINGS = Path.home() / ".gen5w-maps.json"
MARKER = "gen5w-download.json"  # written only after a download has finished
NOW, LATER, SAVED = ("Download the maps and write the USB drive now",
                     "Download to this PC only (write the USB drive later)",
                     "Write the USB drive from a saved download")

# nudl (GPL-3.0, github.com/chenxiaolong/nudl) is fetched from its author's releases, not shipped with
# this kit. The version is pinned; the hash was taken from a download whose SSH signature verified.
NUDL_VERSION = "1.4.0"
NUDL_ZIP = f"nudl-{NUDL_VERSION}-x86_64-pc-windows-msvc.zip"
NUDL_URL = f"https://github.com/chenxiaolong/nudl/releases/download/v{NUDL_VERSION}/{NUDL_ZIP}"
NUDL_SHA256 = "d9c441c108f4c0eab35fd8754c2dd58437c076d08e55801a04ab0e3f38429c2b"
RELEASES = "https://github.com/chenxiaolong/nudl/releases"
log = logging.getLogger("make_map_usb")


def is_cli(exe):
    """A window-only build has no subcommands (or never returns), so ask for help and look."""
    try:
        out = subprocess.run([str(exe), "--help"], capture_output=True, text=True,
                             errors="replace", timeout=15, stdin=subprocess.DEVNULL)
    except (OSError, subprocess.TimeoutExpired):
        return False
    return out.returncode == 0 and "download" in out.stdout and "list" in out.stdout


def sha256(path):
    digest = hashlib.sha256()
    with open(path, "rb") as f:
        for block in iter(lambda: f.read(1 << 20), b""):
            digest.update(block)
    return digest.hexdigest()


def fetch_nudl(dest):
    """Returns the pinned nudl.exe, downloading it if needed. Nothing unverified is ever run."""
    dest.mkdir(parents=True, exist_ok=True)
    archive = dest / NUDL_ZIP
    if not archive.is_file() or sha256(archive) != NUDL_SHA256:
        log.info("getting nudl %s from %s", NUDL_VERSION, NUDL_URL)
        part = archive.with_suffix(".part")
        try:
            with urllib.request.urlopen(NUDL_URL, timeout=60) as reply, open(part, "wb") as out:
                shutil.copyfileobj(reply, out)
        except OSError as e:
            raise Stop(f"could not download nudl ({e}). Check the internet connection and run this again")
        if sha256(part) != NUDL_SHA256:
            part.unlink()
            raise Stop("the downloaded nudl does not match its expected checksum; it was not run")
        part.replace(archive)
    with zipfile.ZipFile(archive) as z:
        z.extract("nudl.exe", dest)
        z.extract("LICENSE", dest)
    return dest / "nudl.exe"


def from_car_logs(stick):
    """Region and car code from the newest Region Kit log on the drive."""
    found = {}
    for path in sorted((stick / "gen5w-logs").glob("*.log")):
        if path.name.endswith("-app.log"):
            continue
        text = path.read_text(encoding="utf-8", errors="replace")
        for key, pattern in (("region", r"ro\.product\.locale\.region=([A-Z]{2})\b"),
                             ("product", r"ro\.build\.product=([A-Z0-9_]+)\."),
                             ("car", r"car code=\[([A-Z0-9]+)")):
            values = re.findall(pattern, text)
            if values:
                found[key] = values[-1]
    # Logs from before 0.2.0 have no car code line; the firmware name carries the same code.
    product = found.pop("product", None)
    if product and "car" not in found:
        found["car"] = normalise(product)
    return found


def normalise(code):
    return code.upper().replace("_", "")


def gen5w_models(listing):
    """The Android Gen5W rows of "nudl list": model ID first, version last, car code before its first dot."""
    rows = []
    for line in listing.splitlines():
        fields = line.split()
        if len(fields) >= 2 and ".S5W_M." in fields[-1]:
            rows.append({"model": fields[0], "version": fields[-1],
                         "car": normalise(fields[-1].split(".")[0]), "line": line.strip()})
    return rows


def map_folder(root):
    """The folder under root that holds the two map archives."""
    for tar in sorted(root.rglob("sw_backup.tar")):
        if (tar.parent / "navi_backup.tar1").is_file():
            return tar.parent
    return None


def choose(question, options, default):
    """Numbered menu. Accepts the number or the value; Enter takes the default."""
    print(f"\n{question}:")
    for number, option in enumerate(options, 1):
        print(f"  {number}. {option}")
    while True:
        answer = ask("Number", default)
        for number, option in enumerate(options, 1):
            if answer.lower() in (str(number), option.lower()):
                return option
        print("Please type one of the numbers.")


def ask_region(logged, remembered):
    """The region to get maps for. A car log is only a hint: it can predate a region change."""
    yes = "Yes, it is already changed"
    no = "No, not yet (or I am keeping my region)"
    if logged in REGIONS:
        print(f"\nYour car's last log showed region {logged} ({REGION_NAMES[logged]}).")
    changed = choose("Have you already changed your head unit's region in Region Kit", (yes, no), None) == yes
    question = ("Which region is your head unit set to now" if changed
                else "Which region do you want your head unit to be")
    labels = [f"{code} - {name}" for code, name in REGION_NAMES.items()]
    default = logged if changed and logged in REGIONS else remembered
    default = str(REGIONS.index(default) + 1) if default in REGIONS else None
    region = REGIONS[labels.index(choose(question + " (the maps will be for it)", labels, default))]
    if not changed and region != logged:
        print(f"\nBefore installing these maps, change the region to {region} in Region Kit "
              "(\"Change region and languages\").")
    return region


def list_models(nudl, brand, region, **popen):
    listing = subprocess.run([str(nudl), "list", "-b", brand, "-r", region], capture_output=True,
                             text=True, errors="replace", stdin=subprocess.DEVNULL, **popen)
    if listing.returncode != 0:
        log.error("%s", listing.stderr.strip())
        raise Stop("nudl could not list models (check the internet connection)")
    rows = gen5w_models(listing.stdout)
    if not rows:
        raise Stop(f"no Android Gen5W (S5W_M) models listed for {brand} in region {region}")
    return rows


def fetch_maps(nudl, brand, region, model, rows, work, run=None, choose_version=None):
    """Downloads one model's maps into work and marks the folder as finished."""
    run = run or (lambda command: subprocess.run(command).returncode)
    chosen = [row for row in rows if row["model"] == model]
    if not chosen:
        raise Stop(f"{model or 'nothing'} is not one of the model IDs listed")
    cars = sorted({row["car"] for row in chosen})
    out = work / f"{brand}-{region}-{model}"
    out.mkdir(parents=True, exist_ok=True)
    (out / MARKER).unlink(missing_ok=True)
    command = [str(nudl), "download", "-b", brand, "-r", region, "-m", model, "-o", str(out)]
    versions = sorted({row["version"] for row in chosen})
    if len(versions) == 1:
        command += ["-v", versions[0]]  # never a non-Gen5W firmware under the same model ID
    log.info("downloading to %s (several GB; run this again to resume if it stops)", out)
    if run(command) != 0:
        version = choose_version(versions) if choose_version and len(versions) > 1 else None
        if version not in versions or run(command + ["-v", version]) != 0:
            raise Stop("download did not finish")
    if not map_folder(out):
        raise Stop(f"the download has no sw_backup.tar + navi_backup.tar1; send the file list of {out}")
    (out / MARKER).write_text(json.dumps({"brand": brand, "region": region, "model": model, "cars": cars,
                                          "date": time.strftime("%Y-%m-%d %H:%M")}), encoding="utf-8")
    return out


def download(nudl, brand, region, car, settings, work):
    rows = list_models(nudl, brand, region)
    mine = [row for row in rows if car and row["car"] == car]
    print(f"\nModels for {brand}, region {region}" + (f" matching your car {car}" if mine else "") + ":\n")
    print("\n".join(row["line"] for row in (mine or rows)))
    if car and not mine:
        log.warning("no model lists your car code %s; check carefully before choosing", car)
    ids = sorted({row["model"] for row in mine})
    # A remembered choice only counts for the same brand, region and car.
    key = f"{brand}|{region}|{car or ''}"
    suggestion = ids[0] if len(ids) == 1 else settings.get("models", {}).get(key)
    model = ask("Model ID (first column above)", suggestion)
    cars = sorted({row["car"] for row in rows if row["model"] == model})
    if cars:
        settings.setdefault("models", {})[key] = model
    if car and cars and car not in cars:
        log.warning("%s is for %s, not for your car %s; Region Kit will refuse these maps",
                    model, ", ".join(cars), car)
    return fetch_maps(nudl, brand, region, model, rows, work, choose_version=lambda versions: ask(
        "Download failed. Type one of these versions, or Enter to stop: " + " ".join(versions)))


def saved_downloads(work):
    """Finished downloads kept on this PC, newest first."""
    found = []
    for marker in work.glob("*/" + MARKER):
        try:
            info = json.loads(marker.read_text(encoding="utf-8"))
            if map_folder(marker.parent) and {"region", "model", "brand", "date"} <= info.keys():
                found.append(dict(info, folder=marker.parent))
        except (OSError, ValueError, AttributeError):
            log.warning("ignoring damaged %s", marker)
    return sorted(found, key=lambda d: d["date"], reverse=True)


def run(args, ui):
    settings = {}
    if SETTINGS.is_file():
        try:
            settings = json.loads(SETTINGS.read_text(encoding="utf-8"))
        except ValueError:
            log.warning("ignoring damaged %s", SETTINGS)

    package = args.package
    if not package.is_file():
        raise Stop(f"package not found: {package}")
    args.work.mkdir(parents=True, exist_ok=True)

    saved = saved_downloads(args.work)
    modes = (NOW, LATER) + ((SAVED,) if saved else ())
    if ui.drives():
        default = NOW
    else:
        print("\nNo USB drive is plugged in. You can download now and write the drive later.")
        default = LATER
    mode = choose("What do you want to do", modes, str(modes.index(default) + 1))
    log.info("mode: %s", mode)

    stick, car = None, {}
    if mode != LATER:
        stick = ui.pick_drive()
        logging.getLogger().addHandler(logging.FileHandler(stick / "gen5w-prepare.log", encoding="utf-8"))
        log.info("drive %s", stick)
        car = from_car_logs(stick)
        if car:
            log.info("read from your car's log: %s", car)

    if args.nudl:
        if not args.nudl.is_file() or not is_cli(args.nudl):
            raise Stop(f"{args.nudl} is not the nudl command line program")
        nudl = args.nudl
    elif os.name == "nt":
        nudl = fetch_nudl(args.work / f"nudl-{NUDL_VERSION}")
    else:
        raise Stop(f"on this system, get nudl from {RELEASES} and pass --nudl")

    if mode == SAVED:
        labels = [f"{d['region']} {d['brand']} {d['model']}, downloaded {d['date']}" for d in saved]
        picked = saved[labels.index(choose("Saved download", labels, "1"))]
        out, region = picked["folder"], picked["region"]
        cars = picked.get("cars", [])
        log.info("checking the saved files (no internet needed)")
        if subprocess.run([str(nudl), "verify", "-d", str(out)]).returncode != 0:
            raise Stop("the saved download is damaged; download it again")
    else:
        brand = choose("Car brand", BRANDS, settings.get("brand", "hyundai"))
        region = ask_region(car.get("region"), settings.get("region"))
        log.info("maps for region %s", region)
        settings.update(brand=brand, region=region)
        free = shutil.disk_usage(args.work).free >> 30
        if free < 30:
            log.warning("only %d GB free in %s; the download may not fit", free, args.work)
        out = download(nudl, brand, region, car.get("car"), settings, args.work)
        SETTINGS.write_text(json.dumps(settings), encoding="utf-8")
        cars = json.loads((out / MARKER).read_text(encoding="utf-8"))["cars"]

    if mode == LATER:
        log.info("maps saved in %s", out)
        log.info("when you have the drive, run this again and choose: %s", SAVED)
        return

    text = drive_picker.summary(stick, region)
    if car.get("region") and car["region"] != region:
        text += (f"\n\nNote: your car's last log showed region {car['region']}; these maps are for {region}. "
                 "If you have not changed the region yet, do that in Region Kit before installing them.")
    if car.get("car") and cars and car["car"] not in cars:
        text += (f"\n\nWarning: these maps are for {', '.join(cars)} but your car is {car['car']}. "
                 "Region Kit will refuse to install them.")
    if not ui.confirm(text):
        raise Stop("cancelled; nothing was written to the drive")
    prepare_usb.build(stick, package, map_folder(out), cars=cars)


def main():
    here = Path(__file__).resolve().parent
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--nudl", type=Path, help="use this nudl program instead of the pinned download")
    parser.add_argument("--work", type=Path, default=Path.home() / "gen5w-maps",
                        help="where downloads are kept (outside OneDrive)")
    parser.add_argument("--package", type=Path, default=here.parent / "dist" / "gen5w.regionkit.zip")
    args = parser.parse_args()
    args.work.mkdir(parents=True, exist_ok=True)
    logging.basicConfig(level=logging.INFO, format="%(asctime)s [%(levelname)s] %(message)s",
                        handlers=[logging.StreamHandler(),
                                  logging.FileHandler(args.work / "gen5w-maps.log", encoding="utf-8")])
    try:
        run(args, drive_picker.make_ui())
    except (Stop, OSError, prepare_usb.tarfile.TarError) as e:
        log.error("%s", e)
        log.info("full log: %s", args.work / "gen5w-maps.log")
        return 1
    except (KeyboardInterrupt, EOFError):
        log.error("cancelled")
        return 1
    log.info("done. If a USB drive was written, safely eject it before unplugging.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
