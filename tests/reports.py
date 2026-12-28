#!/usr/bin/env python3
"""Tests car reports: what leaves the user's drive, and how a report becomes a listed car."""
import re
import sys
import tempfile
from pathlib import Path
from urllib.parse import parse_qs, urlsplit

ROOT = Path(__file__).resolve().parent.parent
sys.path[:0] = [str(ROOT / "pc"), str(ROOT / "tools")]
import cars  # noqa: E402
import prepare_usb  # noqa: E402
import report  # noqa: E402

FORM = (ROOT / ".github/ISSUE_TEMPLATE/car-report.yml").read_text(encoding="utf-8")
T = "2026-12-25 00:58:%02d [%s] [%s] %s\n"

with tempfile.TemporaryDirectory() as tmp:
    logs = Path(tmp) / "gen5w-logs"
    logs.mkdir()
    try:
        report.read(tmp)
        raise AssertionError("reported an empty drive")
    except prepare_usb.Stop:
        pass
    (logs / "20261220-000000.log").write_text(  # the drive was in another car before
        T % (1, "INFO", "probe", "car code=[LX2PE]") + T % (2, "ERROR", "end", "failed: other car"))
    (logs / "20261225-005840.log").write_text(
        T % (0, "INFO", "start", "maps-status") + T % (0, "INFO", "maps.status", "no map job is running")
        + T % (0, "INFO", "end", "maps-status OK") + T % (1, "INFO", "start", "probe")
        + T % (2, "INFO", "probe", "ro.build.product=CN7NPE.KOR.0000.V039.001.260902")
        + T % (2, "INFO", "probe", "nemesis 1.17.4") + T % (2, "INFO", "probe", "packages:")
        + "one.ndash|NDash|0|application|0.4.6|Secret mod|\n"
        + "gen5w.regionkit|Gen5W Region Kit|0|application|0.4.4|Change region|\n"
        + T % (3, "INFO", "probe", "car code=[CN7NPE]") + T % (3, "INFO", "probe", "map codes=[NA]")
        + T % (4, "INFO", "end", "probe OK") + T % (5, "INFO", "start", "maps-install MES backup")
        + T % (6, "INFO", "maps.check", "checked 100/489 files (20%)")
        + T % (7, "WARN", "maps.slot", "owner a@b.com KMHLN4AJ0NU123456 at 25.20485, 55.27078")
        + T % (9, "INFO", "end", "maps-install OK"))
    (logs / "20261225-005840-app.log").write_text(
        T % (8, "ERROR", "crash", "java.lang.Error: x") + "\tat com.gen5w.A\n" + T % (8, "INFO", "scan", "ignored"))
    info, lines = report.read(tmp)
    assert info == {"car_code": "CN7NPE", "firmware": "CN7NPE.KOR.0000.V039.001.260902", "kit": "0.4.4",
                    "nemesis": "1.17.4", "maps": "NA"}, info
    assert lines == ["--- Region Kit 0.4.4", "00:58:05 [INFO] [start] maps-install MES backup",
                     "00:58:07 [WARN] [maps.slot] owner [removed] [removed] at [removed], [removed]",
                     "00:58:08 [ERROR] [crash] java.lang.Error: x", "    at com.gen5w.A",
                     "00:58:09 [INFO] [end] maps-install OK"], lines
    link = report.url(info)
    query = parse_qs(urlsplit(link).query)
    assert len(link) < 2000 and query["car_code"] == ["CN7NPE"] and query["template"] == ["car-report.yml"]

ids = re.findall(r"^    id: (\w+)$", FORM, re.M)
assert set(report.FIELDS) <= set(ids), "the PC app fills in fields the form does not have"
labels = re.findall(r"^      label: (.+)$", FORM, re.M)
for text in (cars.WORKED, cars.MAPS_WORKED, cars.NOT_TRIED):
    assert f"        - {text}\n" in FORM, text


def issue(**answers):
    values = {"Car": "Kia K5 2023 | [x](http://evil)", "Car code": "dl3_pe", "Region Kit version": "0.4.5",
              "Region change": cars.WORKED, "Map installation": cars.MAPS_WORKED, "Firmware": "DL3.USA.1",
              **{k.replace("_", " "): v for k, v in answers.items()}}
    assert set(values) <= set(labels), values
    return "\r\n\r\n".join(f"### {name}\r\n\r\n{values.get(name, '_No response_')}" for name in labels)


def add(body, known, number=7):
    found, problems = cars.car(cars.parse(body))
    assert not problems, problems
    return cars.add(known, found, number)


known = cars.load()
listed = add(issue(), known)
assert listed["DL3PE"] == {"name": "Kia K5 2023 x(http//evil)", "region": "0.4.5", "maps": "0.4.5",
                           "firmware": "DL3.USA.1", "source": "#7"}, listed["DL3PE"]
source = (ROOT / cars.JAVA).read_text(encoding="utf-8")
assert '"CN7N", "CN7N23", "CN7NPE", "DL3PE")' in cars.java(source, listed)
region_only = add(issue(Map_installation=cars.NOT_TRIED), known)
assert '"OSNPE"' not in cars.java(source, known).split("SAME_MAPS")[0], "maps have not worked on a Kona yet"
assert "DL3PE" not in cars.java(source, region_only) and "| DL3PE |" in cars.table(region_only)
later = add(issue(Region_Kit_version="0.4.6"), region_only, 9)["DL3PE"]
assert (later["region"], later["maps"], later["source"]) == ("0.4.5", "0.4.6", "#7, #9")
for body in (issue(), issue(Region_change="Did not work", Map_installation="Stopped or failed")):
    try:
        add(body, listed)
        raise AssertionError("added a report with nothing new")
    except ValueError:
        pass
# A heading typed into the free text cannot replace an earlier answer.
assert cars.parse(issue(What_happened="### Car code\n\nEVIL"))["Car code"] == "dl3_pe"
assert cars.car(cars.parse(issue(Car_code='X"); evil(')))[1]
assert "no log" in cars.reply(issue(Map_installation="Stopped or failed"))
assert "VIN" in cars.reply(issue(What_happened="my car KMHLN4AJ0NU123456"))
good = cars.reply(issue())
assert "fix this" not in good and "VIN" not in good and "not yet" in good

for name, text in cars.outputs(known).items():
    assert (ROOT / name).read_text(encoding="utf-8") == text, f"{name} is out of date: run tools/cars.py write"
print("OK car reports")
