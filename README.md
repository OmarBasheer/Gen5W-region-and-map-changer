# Gen5W region & map changer

A NEMESIS package ("Gen5W Region Kit") for Hyundai/Kia/Genesis Gen5W (S5W_M, Android) head units. It changes the
system region and language list, and installs another region's offline maps. A PC tool downloads the maps and
prepares the USB drive.

## Read this first
| What | Status |
|---|---|
| Region change | Worked on one real unit (CN7N, US firmware) with version 0.1.3 |
| Version 0.2.0 (current app) | Tested against a simulated unit only |
| **Map installation** | **Never run on real hardware** |
| Cars other than CN7N | Never run |
| Windows map kit | Never run on Windows |

- Use at your own risk. A wrong region or map set can disable features or leave navigation unusable.
- Installing maps erases saved destinations and navigation settings. Keep the map backup on.
- Keep the car parked and the engine running while it works.

## You need
- NEMESIS 1.17 or later already installed ([hmg_nemesis](https://github.com/xwtk/hmg_nemesis)).
- A USB drive, exFAT recommended. For maps, room for the new maps and a backup of the current ones.
- For maps: a Windows PC with about 30 GB free.

## Install: region and languages
1. Unzip `releases/gen5w-usb-0.2.0.zip` to the root of an empty USB drive.
2. Park, engine on, plug in the drive and accept the NEMESIS install prompt.
3. Open **Gen5W Region Kit** (NEMESIS, My Packages, Launch).
4. First time: read the first screen, then close without applying and check the log in `gen5w-logs/`.
5. Choose region and languages, check the review screen, apply, restart.

## Install: maps
1. Do steps 1 to 4 above first, so the drive holds your car's log.
2. Unzip `releases/gen5w-map-kit-0.2.1.zip` on the PC and double-click `make_map_usb.bat`.
3. Follow the prompts: drive, car brand, whether you changed the region, target region, car model.
4. In the car, open Region Kit, choose "Install maps", keep "Back up" on and apply.

No drive yet? Choose "Download to this PC only", then later "Write the USB drive from a saved download".

The tool fetches [nudl](https://github.com/chenxiaolong/nudl) 1.4.0 (GPL-3.0, not included) and runs it only if its
SHA-256 matches. It offers to install Python 3 if missing. Downloads and `gen5w-maps.log` are in `gen5w-maps` in
your user folder. On other systems run `python3 pc/make_map_usb.py --nudl <path to nudl>`.

Already have `sw_backup.tar` and `navi_backup.tar1`? Run `python3 pc/prepare_usb.py --cars CN7N` (your car code).

## Undo and recovery
- In Region Kit: "Undo region and language changes" or "Restore the previous maps".
- Unit misbehaves after a region change: copy the `recovery/` files to the root of an empty drive and plug it in.
  It puts NEMESIS into safe mode (stock properties). It does not restore maps.

## Not confirmed
- That `ro.mobis.targetdir` names the car, and that map sets match by the car codes in the firmware list.
  Map sets built by hand without `--cars` make the wizard ask you to type INSTALL.
- Region codes other than ME and KR.
- Whether your firmware has translations for an added language.
- Whether new maps need activation, and the map layout on your unit.
- Europe, Russia and Turkey downloads: nudl did not list them. Europe and Australia units appear to run Linux
  (S5W_L), which NEMESIS does not support.

## Build and test
`./build.sh` writes `dist/gen5w.regionkit.zip` (needs JDK, aapt, dalvik-exchange, zipalign, apksigner,
Android platform 23). `python3 tests/run.py` tests the PC tool and installer logic against a fake unit; screens are
not covered. The signing key is not in this repository, so your own build is signed differently: uninstall the
released package before installing it.

## Layout
- `app/` wizard and installer (Java; root work runs through `nemesis root`)
- `package/NEMESIS.data` package descriptor
- `pc/` map kit and USB builder, `recovery/` emergency stick, `diagnose/` log capture stick, `tests/`
- `releases/` ready-made zips

Ideas for the map steps come from abdullahO2/Gen5W-Map-Converter and for region and language from
abdullahO2/Gen5W_AR; the code here is new.
