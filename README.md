# Gen5W region & map changer

> [!WARNING]
> **Use at your own risk.** Region change and map installation have worked on three cars so far, a CN7N, a CN7N23 and a CN7N PE.
> No other car has been tried. A failure could leave your head unit's navigation or other features unusable.

A NEMESIS package ("Gen5W Region Kit") for Hyundai/Kia/Genesis Gen5W (S5W_M, Android) head units. It changes the
system region and language list, and installs another region's offline maps. A PC tool downloads the maps and
prepares the USB drive.

## Read this first
| What | Status |
|---|---|
| Region change | Worked on real units: CN7N (US firmware, version 0.1.3), CN7N PE (Korean firmware, 0.3.1), and a Kona N, OSNPE (US firmware, 0.4.6) |
| Map installation | Worked on the same two models with version 0.4.4 and on a CN7N23 (US firmware) with 0.4.6, as reported from the cars |
| Going back with "Restore the previous maps" | Tested against a simulated unit only |
| Map installation on a Kona | Not tried on a real car yet |
| Other cars | See [the list of cars](CARS.md); please [report yours](#report-your-car) |
| Windows app | Used on a real PC to download the maps and write the USB drive |

- Use at your own risk. A wrong region or map set can disable features or leave navigation unusable.
- Installing maps erases saved destinations and navigation settings. Keep the map backup on.
- Keep the car parked and the engine running while it works.

## You need
- NEMESIS 1.17 or later already installed ([hmg_nemesis](https://github.com/xwtk/hmg_nemesis)).
- A USB drive, exFAT recommended. For maps, room for the new maps and, on most cars, a backup of the current ones.
- For maps: a Windows PC with about 30 GB free.

## Easiest way: maps and region in one trip
1. On a Windows PC, download `Gen5W-Map-App.exe` from
   [Releases](https://github.com/OmarBasheer/Gen5W-region-and-map-changer/releases/latest) and open it. No Python needed.
   Windows may warn that the publisher is unknown (the app is not code-signed): More info, Run anyway.
2. Choose brand and the region you want, press "Find car models", pick your car and the USB drive, press Start.
3. In the car: park, engine on, plug in the drive, accept the install, open **Gen5W Region Kit**
   (NEMESIS, My Packages, Launch).
4. Check the plan and press Apply. It changes the region if needed, then installs the maps. Restart.

If the region changes but the maps do not install, restart and open Region Kit again; it offers the maps.
No drive yet? Keep the first USB entry to download only, then pick it under "Maps" later.

## Region and languages only
Unzip `releases/gen5w-usb-0.4.8.zip` to the root of an empty USB drive, then follow step 3 and choose your options.

## Other systems, or your own map files
- `python3 pc/make_map_usb.py --nudl <path to nudl>` does the same from a terminal.
- With `sw_backup.tar` and `navi_backup.tar1` already downloaded: `python3 pc/prepare_usb.py --cars CN7N` (your car code).

The PC tools fetch [nudl](https://github.com/chenxiaolong/nudl) 1.4.0 (GPL-3.0, not included) and run it only if its
SHA-256 matches. Downloads and `gen5w-maps.log` are in `gen5w-maps` in your user folder.

## CN7 PE and other cars with encrypted updates
Newer cars (CN7 PE, Ioniq 6, Niro SG2 2025 and others) get `G5W_*.enc` updates that this kit cannot read. For these the
PC tool downloads the same maps from another model of the same brand and region, and uses them only if the map version
and the navigation program version are the ones in the car's own update. Nothing is decrypted. On a CN7N PE the maps
were found one folder deeper (`/storage/navi2/navi`); the installer accepts both layouts.

US and Canadian maps name their folder `Data/Nation/NA` instead of `DATA/NATION/<code>`. Versions before 0.4.6 did not
recognise it and turned map installation off on units with their original US maps.

The 2023 Elantra N (`CN7N23`) is not in the Middle East list. It takes the 2022 Elantra N (`CN7N`) maps: in the US the
two cars get the same update files, and Canada lists them as one model. This worked in a real CN7N23 with 0.4.6.

## Konas
Konas with Gen5W (S5W_M) are the 2021-23 Kona (`OS_PE`, `OS_PE23`), Kona N (`OSNPE`, `OSNPE23`), Kona Hybrid (`OS_H_PE`,
`OSHEV`) and Kona Electric (`OSEV`, `OSPEEV`, `OSPEEV23`; from 2019 or 2020, depending on the region). In each region
Hyundai's file list has the same map archives (size and CRC32) for all of them and for the Elantra N, so from 0.4.8 a map
set made for one is accepted on the others, and a 2023 Kona, which has no Middle East entry, takes the 2022 one's maps.
Other Konas do not have this system: the petrol Kona up to 2020 (`OS`, `OS19`) and the 2024 and later ones (`SX2`).

## Map safety
- The unit has two map slots, and `/oem_data/map_index.cfg` says which one is in use (0 = `/storage/navi`,
  1 = `/storage/navi2`). Any other value is refused.
- New maps go into the slot that is not in use. The unit is switched to them only after every file is verified. Your old
  maps stay in their slot: if anything fails the unit stays on them, and Restore switches back after checking file names
  and sizes. A later official map update may overwrite them.
- Whatever was in the unused slot is replaced, except your original maps from an earlier install. In that case the maps
  in use are replaced instead, with the unit switched to the originals while it copies.
- If the slot setting is missing, or the other slot is missing, too small or not writable, the maps in use are backed up
  to `gen5w-backup/` on the USB drive, verified and then replaced. A failed copy puts them back. Keep that drive.
- After a power cut, plug in the same drive and run the install again.
- The kit cannot tell whether navigation opens after the restart. If it does not, use Restore.
- Slot 1 has been seen in use on a CN7N PE only.

## Report your car
Working or not, a report helps to support more cars. It is public and needs a free GitHub account.
1. In the car, restart after the install, check that navigation opens, then bring the USB drive back to the PC.
2. In the Windows app, choose the drive and press **Report a result**. It shows what will be shared: car code, firmware,
   versions, region, languages, maps and the lines about the install. It leaves out your other installed packages.
3. Press "Copy the log and open the form", choose how it went, paste the log in the last box and submit.

Without the Windows app: `python3 pc/report.py <USB drive>`, or fill in the
[form](https://github.com/OmarBasheer/Gen5W-region-and-map-changer/issues/new?template=car-report.yml) by hand from the
first screen of Region Kit. Never post your VIN, or the whole `gen5w-logs` or `gen5w-diagnose` folder.

For the maintainer: check the report, then set the label `car-confirmed` on it. That proposes a pull request which adds
the car to `cars.json`, [CARS.md](CARS.md) and Region Kit's list of tested cars. Region Kit shows it from the next release.

## Undo and recovery
- In Region Kit: "Undo region and language changes" or "Restore the previous maps".
- Unit misbehaves after a region change: copy the `recovery/` files to the root of an empty drive and plug it in.
  It puts NEMESIS into safe mode (stock properties). It does not restore maps.

## Not confirmed
- That `ro.mobis.targetdir` names the car, and that map sets match by the car codes in the firmware list.
  Map sets built by hand without `--cars` make the wizard ask you to type INSTALL.
- Region codes other than ME and KR.
- Whether your firmware has translations for an added language.
- The map layout on models other than CN7N and CN7N PE.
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
- `pc/` Windows app and USB builder, `recovery/` emergency stick, `diagnose/` log capture stick, `tests/`
- `cars.json`, `tools/cars.py` list of cars the kit has worked on, and how reports are added to it
- `releases/` ready-made zips

Ideas for the map steps come from abdullahO2/Gen5W-Map-Converter and for region and language from
abdullahO2/Gen5W_AR; the code here is new.

## License
[MIT](LICENSE). nudl (GPL-3.0) is not included; the PC tools download it from its author. NEMESIS is a separate
project with its own license.
