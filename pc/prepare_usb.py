#!/usr/bin/env python3
"""Builds the Gen5W Region Kit USB stick. Run it with no arguments and answer the questions."""
import argparse
import hashlib
import logging
import shutil
import sys
import tarfile
from pathlib import Path

CODES = ("MES", "KOR", "USA", "CAN", "IND", "IDN", "JPN", "BRA", "SGP", "RUS", "TUR")
log = logging.getLogger("prepare_usb")


class Stop(Exception):
    pass


def default_package():
    """The car package: your own build if there is one, else the released one."""
    root = Path(__file__).resolve().parent.parent
    built = root / "dist" / "gen5w.regionkit.zip"
    return built if built.is_file() else root / "releases" / "gen5w.regionkit.zip"


def ask(question, default=None):
    hint = f" [{default}]" if default else ""
    answer = input(f"{question}{hint}: ").strip().strip('"').strip("'")
    return answer or (default or "")


def extract(tar_path, dest):
    """Extracts a map archive, refusing links and paths that would leave dest."""
    log.info("extracting %s", tar_path.name)
    with tarfile.open(tar_path) as tar:
        for member in tar:
            parts = [p for p in member.name.replace("\\", "/").split("/") if p not in ("", ".")]
            if not parts:
                continue
            if member.name.startswith("/") or ".." in parts or ":" in parts[0]:
                raise Stop(f"unsafe path in {tar_path.name}: {member.name}")
            if member.issym() or member.islnk():
                log.warning("skipping link %s", member.name)
                continue
            # The update archives wrap some content in navi_backup/; the unit wants it at the top.
            if parts[0] == "navi_backup":
                parts = parts[1:]
            if not parts:
                continue
            target = dest.joinpath(*parts)
            if member.isdir():
                target.mkdir(parents=True, exist_ok=True)
            elif member.isfile():
                target.parent.mkdir(parents=True, exist_ok=True)
                with tar.extractfile(member) as src, open(target, "wb") as out:
                    shutil.copyfileobj(src, out, 1024 * 1024)


def md5(path):
    digest = hashlib.md5()
    with open(path, "rb") as f:
        for block in iter(lambda: f.read(1024 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()


def write_manifest(navi, region, out, cars=()):
    files = sorted(p for p in navi.rglob("*") if p.is_file())
    lines = [f"# region={region}"]
    if cars:
        lines.append("# cars=" + ",".join(cars))
    for number, path in enumerate(files, 1):
        if number % max(1, len(files) // 10) == 0:
            log.info("checksums: %d of %d files", number, len(files))
        rel = path.relative_to(navi).as_posix()
        if "\t" in rel or "\n" in rel:
            raise Stop(f"unsupported file name: {rel!r}")
        lines.append(f"{md5(path)}\t{path.stat().st_size}\t{rel}")
    out.write_text("\n".join(lines) + "\n", encoding="utf-8", newline="\n")
    log.info("manifest lists %d files", len(files))


def add_maps(source, stick, cars=(), want=None):
    tars = [source / "sw_backup.tar"] + sorted(
        p for p in source.glob("navi_backup.tar*") if p.suffix != ".md5")
    if not tars[0].is_file() or len(tars) < 2:
        raise Stop(f"sw_backup.tar and navi_backup.tar1 are needed in {source}")
    need = int(sum(p.stat().st_size for p in tars) * 1.15)
    free = shutil.disk_usage(stick).free
    if free < need:
        raise Stop(f"the drive needs {need >> 20} MB free, it has {free >> 20} MB")

    work = stick / "maps" / "_extracting"
    shutil.rmtree(work, ignore_errors=True)
    navi = work / "navi"
    navi.mkdir(parents=True)
    for tar in tars:
        extract(tar, navi)
    for extra in list(source.glob("*.md5")) + list(source.glob("*.txt")):
        shutil.copyfile(extra, navi / extra.name)

    nation = navi / "DATA" / "NATION"
    found = sorted(p.name for p in nation.iterdir() if p.is_dir()) if nation.is_dir() else []
    if not (navi / "BIN").is_dir() or not found:
        raise Stop("the archives do not contain BIN and DATA/NATION/<code>")
    if len(found) == 1:
        region = found[0]
    elif want in found:
        region = want
    else:
        region = ask(f"Several map codes found {found}. Which one", found[0]).upper()
    if region not in found:
        raise Stop(f"{region} is not in these maps")
    if region not in CODES:
        log.warning("%s is not a map code this kit knows; the unit may refuse it", region)

    write_manifest(navi, region, work / "manifest.tsv", cars)
    final = stick / "maps" / region
    shutil.rmtree(final, ignore_errors=True)
    work.rename(final)
    log.info("map set %s is ready", region)


def build(stick, package, maps=None, replace=False, cars=(), want=None):
    if not stick.is_dir():
        raise Stop(f"{stick} is not a folder")
    if not package.is_file():
        raise Stop(f"package not found: {package} (run build.sh or unpack the release)")
    descriptor = stick / "NEMESIS.data"
    if descriptor.is_file() and "gen5w" not in descriptor.read_text(errors="replace") and not replace:
        raise Stop(f"{descriptor} belongs to something else; use an empty drive")
    (stick / "packages").mkdir(exist_ok=True)
    (stick / "gen5w-logs").mkdir(exist_ok=True)
    shutil.copyfile(package, stick / "packages" / "gen5w.regionkit.zip")
    descriptor.write_text(
        "[nemesis]\nversion=1.0\ntype=install\npath=packages/gen5w.regionkit.zip\n",
        encoding="utf-8", newline="\n")
    log.info("package copied")
    if maps:
        add_maps(maps, stick, cars, want)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--usb", type=Path, help="root of the USB drive")
    parser.add_argument("--maps", type=Path, help="folder with sw_backup.tar and navi_backup.tar1")
    parser.add_argument("--cars", default="", help="car codes the maps are for, e.g. CN7N (comma separated)")
    parser.add_argument("--package", type=Path, default=default_package())
    args = parser.parse_args()

    logging.basicConfig(level=logging.INFO, format="%(asctime)s [%(levelname)s] %(message)s",
                        handlers=[logging.StreamHandler()])
    interactive = args.usb is None
    stick = args.usb or Path(ask("USB drive folder (for example E:\\ or /media/me/USB)"))
    maps = args.maps
    if interactive and ask("Add maps to the drive? (y/n)", "n").lower().startswith("y"):
        maps = Path(ask("Folder with sw_backup.tar and navi_backup.tar1"))
    try:
        if stick.is_dir():
            logging.getLogger().addHandler(logging.FileHandler(stick / "gen5w-prepare.log", encoding="utf-8"))
        build(stick, args.package, maps,
              cars=[c.strip().upper().replace("_", "") for c in args.cars.split(",") if c.strip()])
    except (Stop, OSError, tarfile.TarError) as e:
        log.error("%s", e)
        return 1
    log.info("done. Safely eject the drive, then plug it into the car.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
