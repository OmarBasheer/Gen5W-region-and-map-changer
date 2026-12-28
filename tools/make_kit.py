#!/usr/bin/env python3
"""Writes dist/gen5w-map-kit.zip: the guided .bat, the PC scripts it runs and the car package."""
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
FILES = ("make_map_usb.bat", "LICENSE", "pc/make_map_usb.py", "pc/prepare_usb.py", "pc/drive_picker.py",
         "releases/gen5w.regionkit.zip")


def build(out):
    out.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as kit:
        for name in FILES:
            data = (ROOT / name).read_bytes()
            if name.endswith(".bat"):
                data = data.replace(b"\r\n", b"\n").replace(b"\n", b"\r\n")
            kit.writestr("gen5w-map-kit/" + name, data)
    return out


if __name__ == "__main__":
    print("wrote", build(ROOT / "dist" / "gen5w-map-kit.zip"))
