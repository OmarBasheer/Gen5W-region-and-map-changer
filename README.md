# Gen5W Region Kit

A NEMESIS package for Gen5W (S5W_M) head units that changes the system region and language list, and installs
another region's offline maps. **Untested on a real head unit.**

## Need
- NEMESIS 1.17 or later already installed (unit software 250818+).
- A USB drive, exFAT recommended. For maps it must hold the new maps and a backup of the current ones.
- For maps: `sw_backup.tar` and `navi_backup.tar1` from the official updater, and Python 3 on a PC.

## Use
1. Unpack the release and run `python3 pc/prepare_usb.py`. It asks for the drive and, optionally, the map folder.
2. Park, engine on, plug in the drive. Accept the NEMESIS install prompt.
3. Open **Gen5W Region Kit** from NEMESIS (My Packages, Launch).
4. **First run:** check the first screen, then close without applying. Send the file in `gen5w-logs/` for review.
5. Choose region/languages and/or maps, check the review screen, apply, restart.

## One step on Windows
Double-click `make_map_usb.bat`. Pick the USB drive in the window (only removable drives are listed), confirm
your car model, and confirm the write. It asks whether you have already changed the region and which one the maps
should be for. The car code, and a region hint, come from the drive's `gen5w-logs`.

No drive yet? Choose "Download to this PC only". Later, run it again and choose "Write the USB drive from a
saved download"; it checks the saved files and needs no internet once downloaded.

nudl is not included. The tool downloads version 1.4.0 (GPL-3.0) from its author's GitHub releases and runs it
only if the SHA-256 matches. Downloads and the log `gen5w-maps.log` are in `gen5w-maps` in your user folder.
Needs Python 3; the launcher offers to install it.

## Undo
- Wizard: "Undo region and language changes" or "Restore the previous maps".
- Unit will not boot properly after a region change: copy the `recovery/` files to the root of an empty
  drive and plug it in. It puts NEMESIS into safe mode (stock properties). It does not restore maps.

## Not confirmed
- Any car except CN7N. Region change is the only thing run on a real unit; map install on none.
- That `ro.mobis.targetdir` names the car, and that map sets match by the car codes in the firmware list.
  Map sets built by hand carry no car codes (pass `--cars`), and the wizard then asks you to type INSTALL.
- Europe, Russia and Turkey downloads: nudl did not list them.
- Region codes other than ME and KR.
- Europe and Australia are not offered: their units appear to run Linux (S5W_L), which NEMESIS does not support.
- Whether your firmware has translations for an added language.
- Whether new maps need activation, and the map layout on your unit.
- The navigation data erase (`pm clear`) removes saved destinations.

## Build and test
`./build.sh` writes `dist/gen5w.regionkit.zip`. `python3 tests/run.py` tests the PC tool and the installer
logic against a fake unit. The screens are not covered by tests.

## Layout
- `app/` wizard and installer (Java; root work runs through `nemesis root`)
- `package/NEMESIS.data` package descriptor
- `pc/` USB builder, `recovery/` emergency stick, `tests/`

Ideas for the map steps come from abdullahO2/Gen5W-Map-Converter and for region/language from
abdullahO2/Gen5W_AR; the code here is new.
