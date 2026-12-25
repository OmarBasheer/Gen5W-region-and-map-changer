#!/usr/bin/env python3
"""Keeps the list of cars the kit has worked on, and adds cars to it from "Car report" issues.

cars.py write        write CARS.md and the list in Car.java from cars.json
cars.py check        read a report (environment ISSUE_BODY) and print the reply to it
cars.py add NUMBER   add the car in that report to cars.json, then write; prints the car code

A report is text from strangers: every value is matched against a pattern before it is used.
"""
import json
import os
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
JAVA = "app/src/com/gen5w/regionkit/core/Car.java"
WORKED = "Worked"
MAPS_WORKED = "Worked, navigation opens with the new maps"
NOT_TRIED = "Not tried"
HEAD = """# Cars it has worked on

Written by `tools/cars.py` from `cars.json`; do not edit by hand. A version means it worked with that version of
Region Kit, as reported from the car. "Working" is one report, not a promise: use it at your own risk.

Your car is not here, or something went wrong?
[Send a report](https://github.com/OmarBasheer/Gen5W-region-and-map-changer/issues/new?template=car-report.yml).

| Car code | Car | Region change | Map installation | Firmware | Report |
|---|---|---|---|---|---|
"""


def parse(body):
    """The answers in an issue made from the form: {label: answer}, empty answers left out."""
    parts = re.split(r"^### (.+?)\s*$", body.replace("\r", ""), flags=re.M)
    answers = {}
    for label, text in zip(parts[1::2], parts[2::2]):
        if text.strip() and text.strip() != "_No response_":
            answers.setdefault(label, text.strip())  # the first wins: the free text comes later in the form
    return answers


def car(answers):
    """The checked values of a report, and what is wrong with it."""
    problems = []

    def value(label, pattern, needed=True):
        text = answers.get(label, "")
        if re.fullmatch(pattern, text):
            return text
        if text or needed:
            problems.append(f"\"{label}\" is missing or not in the expected form")
        return ""

    code = re.sub(r"[\s_]", "", answers.get("Car code", "")).upper()
    if not re.fullmatch(r"[A-Z][A-Z0-9]{1,11}", code):
        problems.append("\"Car code\" must be the code Region Kit shows, such as CN7N")
        code = ""
    return {
        "code": code,
        "name": " ".join(re.sub(r"[^\w .,()/+-]|_", "", answers.get("Car", "").split("\n")[0]).split())[:60],
        "kit": value("Region Kit version", r"\d{1,3}\.\d{1,3}\.\d{1,3}"),
        "firmware": value("Firmware", r"[A-Za-z0-9.]{1,60}", needed=False),
        "region_worked": answers.get("Region change") == WORKED,
        "maps_worked": answers.get("Map installation") == MAPS_WORKED,
        "failed": any(answers.get(k) not in (good, NOT_TRIED)
                      for k, good in (("Region change", WORKED), ("Map installation", MAPS_WORKED))),
    }, problems


def load():
    return json.loads((ROOT / "cars.json").read_text(encoding="utf-8"))


def reply(body):
    answers = parse(body)
    report, problems = car(answers)
    if report["failed"] and "Log" not in answers:
        problems.append("something went wrong but there is no log; press \"Report a result\" in the PC app to get one")
    lines = ["Thank you for the report."]
    if problems:
        lines += ["", "Please edit it (the ... menu, Edit) and fix this:", ""] + [f"- {p}" for p in problems]
    code = report["code"]
    if code:
        known = load().get(code)
        lines += ["", f"`{code}` is {'already' if known else 'not yet'} in "
                      "[the list of cars](https://github.com/OmarBasheer/Gen5W-region-and-map-changer/blob/HEAD/CARS.md)."]
    # The shape of a VIN: 17 letters and digits without I, O and Q, with both kinds in it.
    if re.search(r"\b(?=[A-Z0-9]*\d)(?=[A-Z0-9]*[A-Z])[A-HJ-NPR-Z0-9]{17}\b", body):
        lines += ["", "**This report seems to contain a VIN, and it is public.** Editing keeps the old text visible in "
                      "the edit history, so also delete that revision there."]
    return "\n".join(lines)


def add(cars, report, number):
    """Adds or improves a car. A result that already worked is never taken back by a later report."""
    if not (report["region_worked"] or report["maps_worked"]):
        raise ValueError("the report does not say that anything worked, so there is nothing to add")
    code = report["code"]
    new = dict(cars.get(code) or {"name": report["name"], "region": "", "maps": "", "firmware": "", "source": ""})
    changed = False
    for key in ("region", "maps"):
        if report[key + "_worked"] and not new[key]:
            new[key], changed = report["kit"], True
    if not changed:
        raise ValueError(f"{code} is already listed with these results")
    new["firmware"] = new["firmware"] or report["firmware"]
    new["source"] = ", ".join(filter(None, [new["source"], f"#{number}"]))
    return dict(sorted({**cars, code: new}.items()))


def table(cars):
    rows = []
    for code, c in cars.items():
        source = re.sub(r"#(\d+)", r"[#\1](https://github.com/OmarBasheer/Gen5W-region-and-map-changer/issues/\1)",
                        c["source"])
        rows.append(f"| {code} | {c['name']} | {c['region'] or 'not reported'} | {c['maps'] or 'not reported'} "
                    f"| {c['firmware'] or 'not reported'} | {source} |")
    return HEAD + "\n".join(rows) + "\n"


def java(text, cars):
    """Region Kit calls a car verified only when both the region change and the maps have worked."""
    codes = ", ".join(f'"{code}"' for code, c in cars.items() if c["region"] and c["maps"])
    text, count = re.subn(r"(WORKED = Arrays\.asList\()[^)]*\)", lambda m: m[1] + codes + ")", text)
    if count != 1:
        raise ValueError(f"no list of cars found in {JAVA}")
    return text


def outputs(cars):
    source = (ROOT / JAVA).read_text(encoding="utf-8")
    return {"cars.json": json.dumps(cars, indent=2, ensure_ascii=False) + "\n",
            "CARS.md": table(cars), JAVA: java(source, cars)}


def write(cars):
    for name, text in outputs(cars).items():
        (ROOT / name).write_text(text, encoding="utf-8")


def main(args):
    if args == ["write"]:
        write(load())
    elif args == ["check"]:
        print(reply(os.environ["ISSUE_BODY"]))
    elif len(args) == 2 and args[0] == "add" and args[1].isdigit():
        report, problems = car(parse(os.environ["ISSUE_BODY"]))
        if problems:
            raise ValueError("; ".join(problems))
        write(add(load(), report, int(args[1])))
        print(report["code"])
    else:
        print(__doc__)
        return 2
    return 0


if __name__ == "__main__":
    try:
        sys.exit(main(sys.argv[1:]))
    except ValueError as e:
        print(e, file=sys.stderr)
        sys.exit(1)
