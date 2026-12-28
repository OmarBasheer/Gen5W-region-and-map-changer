#!/usr/bin/env python3
"""Turns the car's logs on a USB drive into a short report that is safe to post in public.

Only what is named here is copied. The rest of a log, such as the list of other installed packages, stays out.
"""
import re
import sys
from pathlib import Path
from urllib.parse import urlencode

import prepare_usb
from make_map_usb import normalise

NEW_ISSUE = "https://github.com/OmarBasheer/Gen5W-region-and-map-changer/issues/new"
MAX_LINES = 60
# Form field ID (see .github/ISSUE_TEMPLATE/car-report.yml) and where a log has its value.
FIELDS = {
    "car_code": r"\[probe\] car code=\[([A-Z0-9]+)",
    "firmware": r"\[probe\] ro\.build\.product=([\w.-]{1,60})",
    "kit": r"^gen5w\.regionkit\|[^|\n]*\|[^|\n]*\|[^|\n]*\|([\w.-]{1,20})",
    "nemesis": r"\[probe\] nemesis ([\w.-]{1,20})",
    "region": r"\[probe\] ro\.product\.locale\.region=(\w{2,3})\b",
    "languages": r"\[probe\] persist\.sys\.language_list=([\w,]{1,100})",
    "maps": r"\[probe\] map codes=\[([A-Z, ]{2,40})\]",
    "slot": r"\[probe\] map slot=(\d)\b",
}
LINE = re.compile(r"\d{4}-\d\d-\d\d (\d\d:\d\d:\d\d) \[(\w+)\] \[([\w.]+)\] (.*)")
NOISE = re.compile(r"\bprobe\b|maps-status|no map job is running")  # written every time the kit is opened
STEPS = re.compile(r"maps\.\w+|lang(\.\w+)?|locale|start|end|crash|job")
PROGRESS = re.compile(r"(checked|copied) \d+.*\(\d+%\)$")
PRIVATE = [(re.compile(r"\b(?=[A-Z0-9]*\d)[A-HJ-NPR-Z0-9]{17}\b"), "[removed]"),  # shaped like a VIN
           (re.compile(r"\S+@\S+\.\w+"), "[removed]"),
           (re.compile(r"-?\b\d{1,3}\.\d{4,}\b(?!\.\d)"), "[removed]")]  # shaped like a coordinate


def clean(text):
    for pattern, mask in PRIVATE:
        text = pattern.sub(mask, text)
    return text[:300]


def fields(text):
    found = {}
    for key, pattern in FIELDS.items():
        values = re.findall(pattern, text, re.M)
        if values:
            found[key] = values[-1]
    if "car_code" not in found and "firmware" in found:  # logs from before 0.2.0
        found["car_code"] = normalise(found["firmware"].split(".")[0])
    return found


def job_lines(texts):
    """The lines about region, language and map jobs of one session, from the root side's log and the app's."""
    lines, crash = [], 0
    for text in texts:
        for raw in text.splitlines():
            m = LINE.match(raw)
            if m:
                clock, level, step, message = m.groups()
                crash = 12 if step == "crash" else 0
                if STEPS.fullmatch(step) and not PROGRESS.search(message) and not NOISE.search(message):
                    lines.append((m.group(0)[:19], f"{clock} [{level}] [{step}] {clean(message)}"))
            elif crash and lines:  # the start of a stack trace
                crash -= 1
                lines.append((lines[-1][0], "    " + clean(raw.strip())))
    lines.sort(key=lambda item: item[0])
    return [line for _, line in lines]


def read(drive):
    """(form fields, log lines) from the drive. A drive used in several cars reports the last one."""
    folder = Path(drive) / "gen5w-logs"
    sessions = {}
    for path in sorted(folder.glob("*.log")):
        name = path.stem.removesuffix("-app")
        sessions.setdefault(name, []).append(path.read_text(encoding="utf-8", errors="replace"))
    found = [(fields("\n".join(texts)), texts) for _, texts in sorted(sessions.items())]
    codes = [f["car_code"] for f, _ in found if "car_code" in f]
    if not codes:
        raise prepare_usb.Stop("no Region Kit logs on this drive. Open Region Kit in the car with the drive "
                               "plugged in, then bring the drive back here")
    info, lines = {}, []
    for values, texts in found:
        if values.get("car_code") != codes[-1]:
            continue
        info.update(values)
        session = job_lines(texts)
        if session:
            lines += [f"--- Region Kit {values.get('kit', '?')}"] + session
    if len(lines) > MAX_LINES:
        lines = [f"({len(lines) - MAX_LINES} earlier lines left out)"] + lines[-MAX_LINES:]
    return info, lines or ["(no region change or map installation in these logs)"]


def url(info):
    """The report form with the car's details filled in. The log is pasted: Windows cuts long links."""
    return NEW_ISSUE + "?" + urlencode({"template": "car-report.yml", "title": f"Car report: {info['car_code']}", **info})


def main():
    if len(sys.argv) != 2:
        print("usage: report.py USB_DRIVE")
        return 2
    try:
        info, lines = read(sys.argv[1])
    except (prepare_usb.Stop, OSError) as e:
        print(e)
        return 1
    print("Log for the last box of the form:\n")
    print("\n".join(lines))
    print("\nOpen this link to report:\n" + url(info))
    return 0


if __name__ == "__main__":
    sys.exit(main())
