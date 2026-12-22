#!/usr/bin/env python3
"""Downloads map data with the nudl command line tool and builds the Region Kit USB drive."""
import argparse
import json
import logging
import os
import subprocess
import sys
from pathlib import Path

import prepare_usb
from prepare_usb import Stop, ask

REGIONS = ("US", "ME", "KR", "CA", "IN", "ID", "JP", "BR", "SG", "RU", "TR")
BRANDS = ("hyundai", "kia", "genesis")
SETTINGS = Path.home() / ".gen5w-maps.json"
DEFAULT_NUDL = Path.home() / "OneDrive" / "Desktop" / "nudl-dev-x86_64-pc-windows-msvc"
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
    while True:
        answer = ask(f"{question} ({', '.join(options)})", default)
        for option in options:
            if answer.lower() == option.lower():
                return option
        print("Please type one of the listed values.")


def download(nudl, brand, region, settings, work):
    print(f"\nModels for {brand}, region {region}:\n")
    if subprocess.run([str(nudl), "list", "-b", brand, "-r", region]).returncode != 0:
        raise Stop("nudl could not list models")
    model = ask("Model ID from the list above (look for your car, e.g. CN7N)", settings.get("model"))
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
    where = args.nudl or Path(settings.get("nudl") or DEFAULT_NUDL)
    if not where.exists():
        where = Path(ask("Folder that contains nudl"))
    nudl = find_nudl(where)
    settings["nudl"] = str(where)

    brand = choose("Brand", BRANDS, settings.get("brand", "hyundai"))
    print("\nPick the region your head unit is set to NOW (first screen of Region Kit).")
    region = choose("Region", REGIONS, settings.get("region"))
    settings.update(brand=brand, region=region)

    out = download(nudl, brand, region, settings, args.work)
    SETTINGS.write_text(json.dumps(settings), encoding="utf-8")
    maps = map_folder(out)
    if not maps:
        raise Stop(f"the download has no sw_backup.tar + navi_backup.tar1; send the file list of {out}")

    drives = usb_drives()
    if drives:
        print(f"\nRemovable drives: {', '.join(drives)}")
    stick = Path(ask("USB drive (exFAT)", drives[0] if len(drives) == 1 else None))
    if not stick.is_dir() or not str(stick).strip("."):
        raise Stop("that drive is not there")
    logging.getLogger().addHandler(logging.FileHandler(stick / "gen5w-prepare.log", encoding="utf-8"))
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
