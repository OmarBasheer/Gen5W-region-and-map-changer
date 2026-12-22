#!/usr/bin/env python3
"""Downloads map data with the nudl command line tool and builds the Region Kit USB drive."""
import argparse
import json
import logging
import os
import re
import subprocess
import sys
import urllib.request
import zipfile
from pathlib import Path

import prepare_usb
from prepare_usb import Stop, ask

REGIONS = ("US", "ME", "KR", "CA", "IN", "ID", "JP", "BR", "SG", "RU", "TR")
BRANDS = ("hyundai", "kia", "genesis")
SETTINGS = Path.home() / ".gen5w-maps.json"
DEFAULT_NUDL = Path.home() / "OneDrive" / "Desktop" / "nudl-dev-x86_64-pc-windows-msvc"
RELEASES = "https://github.com/chenxiaolong/nudl/releases"
API = "https://api.github.com/repos/chenxiaolong/nudl/releases/latest"
log = logging.getLogger("make_map_usb")


def is_cli(exe):
    """A window-only build has no subcommands (or never returns), so ask for help and look."""
    try:
        out = subprocess.run([str(exe), "--help"], capture_output=True, text=True,
                             errors="replace", timeout=15, stdin=subprocess.DEVNULL)
    except (OSError, subprocess.TimeoutExpired):
        return False
    return out.returncode == 0 and "download" in out.stdout and "list" in out.stdout


def find_nudl(where):
    if where.is_file():
        candidates = [where]
    else:
        candidates = sorted(p for p in where.rglob("nudl*") if p.is_file()
                            and (p.suffix.lower() == ".exe" or os.name != "nt"))
    for exe in candidates:
        log.info("checking %s", exe)
        if is_cli(exe):
            return exe
    raise Stop(f"no nudl command line program in {where}. If that folder only has the window "
               f"version, get the command line zip for Windows from {RELEASES}")


def fetch_nudl(dest):
    """Downloads the official Windows command line release of nudl, after asking."""
    if os.name != "nt" or not ask("Download nudl from its official GitHub page now? (y/n)", "y").lower().startswith("y"):
        raise Stop(f"get the command line zip for Windows from {RELEASES}")
    with urllib.request.urlopen(API, timeout=30) as reply:
        assets = json.load(reply)["assets"]
    wanted = [a for a in assets if re.fullmatch(r"nudl-[\d.]+-x86_64-pc-windows-msvc\.zip", a["name"])]
    if not wanted:
        raise Stop(f"no Windows download found; get it from {RELEASES}")
    dest.mkdir(parents=True, exist_ok=True)
    archive = dest / wanted[0]["name"]
    log.info("downloading %s", wanted[0]["browser_download_url"])
    urllib.request.urlretrieve(wanted[0]["browser_download_url"], archive)
    with zipfile.ZipFile(archive) as z:
        z.extractall(dest)
    return find_nudl(dest)


def from_car_logs(stick):
    """Region and car code from the newest Region Kit log on the drive."""
    found = {}
    for path in sorted((stick / "gen5w-logs").glob("*.log")):
        if path.name.endswith("-app.log"):
            continue
        text = path.read_text(encoding="utf-8", errors="replace")
        for key, pattern in (("region", r"ro\.product\.locale\.region=([A-Z]{2})\b"),
                             ("car", r"ro\.build\.product=([A-Z0-9]+)\.")):
            values = re.findall(pattern, text)
            if values:
                found[key] = values[-1]
    return found


def pick_drive():
    drives = usb_drives()
    if len(drives) == 1:
        print(f"Using USB drive {drives[0]}")
        return Path(drives[0])
    if drives:
        print("Removable drives: " + ", ".join(drives))
    stick = Path(ask("USB drive (for example E:\\)"))
    if not stick.is_dir() or str(stick) == ".":
        raise Stop("that drive is not there")
    return stick


def map_folder(root):
    """The folder under root that holds the two map archives."""
    for tar in sorted(root.rglob("sw_backup.tar")):
        if (tar.parent / "navi_backup.tar1").is_file():
            return tar.parent
    return None


def usb_drives():
    if os.name != "nt":
        return []
    import ctypes
    mask = ctypes.windll.kernel32.GetLogicalDrives()
    drives = [f"{chr(65 + i)}:\\" for i in range(26) if mask >> i & 1]
    return [d for d in drives if ctypes.windll.kernel32.GetDriveTypeW(d) == 2]  # 2 = removable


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


def download(nudl, brand, region, car, settings, work):
    listing = subprocess.run([str(nudl), "list", "-b", brand, "-r", region],
                             capture_output=True, text=True, errors="replace")
    if listing.returncode != 0:
        log.error("%s", listing.stderr.strip())
        raise Stop("nudl could not list models (check the internet connection)")
    lines = [line for line in listing.stdout.splitlines() if line.strip()]
    matches = [line for line in lines if car and car.lower() in line.lower()]
    print(f"\nModels for {brand}, region {region}:\n")
    print("\n".join(matches or lines))
    suggestion = matches[0].split()[0] if len(matches) == 1 else settings.get("model")
    model = ask("Model ID (first column above)", suggestion)
    if not model:
        raise Stop("no model chosen")
    settings["model"] = model
    out = work / f"{brand}-{region}-{model}"
    out.mkdir(parents=True, exist_ok=True)
    command = [str(nudl), "download", "-b", brand, "-r", region, "-m", model, "-o", str(out)]
    log.info("downloading to %s (several GB; run this again to resume if it stops)", out)
    if subprocess.run(command).returncode != 0:
        version = ask("Download failed. If nudl listed several versions, type one (or Enter to stop)")
        if not version or subprocess.run(command + ["-v", version]).returncode != 0:
            raise Stop("download did not finish")
    return out


def run(args):
    settings = {}
    if SETTINGS.is_file():
        try:
            settings = json.loads(SETTINGS.read_text(encoding="utf-8"))
        except ValueError:
            log.warning("ignoring damaged %s", SETTINGS)

    package = args.package
    if not package.is_file():
        raise Stop(f"package not found: {package}")
    print("\nPlug in the USB drive you use in the car (exFAT).")
    stick = pick_drive()
    logging.getLogger().addHandler(logging.FileHandler(stick / "gen5w-prepare.log", encoding="utf-8"))
    car = from_car_logs(stick)
    if car:
        log.info("read from your car's log: %s", car)

    where = args.nudl or Path(settings.get("nudl") or DEFAULT_NUDL)
    try:
        if not where.exists():
            raise Stop(f"{where} does not exist")
        nudl = find_nudl(where)
    except Stop as e:
        log.warning("%s", e)
        where = args.work / "nudl"
        nudl = find_nudl(where) if any(where.rglob("nudl.exe")) else fetch_nudl(where)
    settings["nudl"] = str(where)

    brand = choose("Car brand", BRANDS, settings.get("brand", "hyundai"))
    region = car.get("region")
    if region in REGIONS:
        log.info("region %s (what your head unit is set to)", region)
    else:
        region = choose("Region your head unit is set to now (first screen of Region Kit)",
                        REGIONS, settings.get("region"))
    settings.update(brand=brand, region=region)

    out = download(nudl, brand, region, car.get("car"), settings, args.work)
    SETTINGS.write_text(json.dumps(settings), encoding="utf-8")
    maps = map_folder(out)
    if not maps:
        raise Stop(f"the download has no sw_backup.tar + navi_backup.tar1; send the file list of {out}")
    prepare_usb.build(stick, package, maps)


def main():
    here = Path(__file__).resolve().parent
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--nudl", type=Path, help="nudl program or the folder holding it")
    parser.add_argument("--work", type=Path, default=Path.home() / "gen5w-maps",
                        help="where downloads are kept (outside OneDrive)")
    parser.add_argument("--package", type=Path, default=here.parent / "dist" / "gen5w.regionkit.zip")
    logging.basicConfig(level=logging.INFO, format="%(asctime)s [%(levelname)s] %(message)s",
                        handlers=[logging.StreamHandler()])
    try:
        run(parser.parse_args())
    except (Stop, OSError, prepare_usb.tarfile.TarError) as e:
        log.error("%s", e)
        return 1
    except (KeyboardInterrupt, EOFError):
        log.error("cancelled")
        return 1
    log.info("done. Safely eject the drive, then plug it into the car.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
