#!/usr/bin/env python3
"""Lets the user pick a removable drive from a list. Only removable, non-system drives are offered."""
import os
import shutil
from pathlib import Path

from prepare_usb import Stop, ask

DRIVE_REMOVABLE = 2


def removable_drives():
    if os.name != "nt":
        return []
    import ctypes
    kernel = ctypes.windll.kernel32
    system = os.environ.get("SystemDrive", "C:").upper()
    mask = kernel.GetLogicalDrives()
    drives = []
    for i in range(26):
        letter = f"{chr(65 + i)}:"
        root = letter + "\\"
        if not mask >> i & 1 or letter == system or kernel.GetDriveTypeW(root) != DRIVE_REMOVABLE:
            continue
        label, fs = ctypes.create_unicode_buffer(261), ctypes.create_unicode_buffer(261)
        if not kernel.GetVolumeInformationW(root, label, 261, None, None, None, fs, 261):
            continue  # card reader slot with no card
        usage = shutil.disk_usage(root)
        drives.append({"path": root, "label": label.value, "fs": fs.value,
                       "free": usage.free, "total": usage.total})
    return drives


def describe(drive):
    return (f"{drive['path']}  {drive['label'] or '(no name)'}  {drive['fs']}  "
            f"{drive['free'] / 1e9:.0f} GB free of {drive['total'] / 1e9:.0f} GB")


def summary(stick, region):
    text = (f"Write to {stick}?\n\nThis adds or replaces:\n  NEMESIS.data\n  packages\\gen5w.regionkit.zip\n"
            f"  the {region} map set under maps\\\n\nOther files on the drive are left alone.")
    fs = next((d["fs"] for d in removable_drives() if d["path"] == str(stick)), "")
    if fs and fs.upper() != "EXFAT":
        text += f"\n\nWarning: this drive is {fs}. exFAT is recommended; large files may not fit otherwise."
    return text


class ConsoleUI:
    def __init__(self, drives=removable_drives):
        self.drives = drives

    def pick_drive(self):
        while True:
            found = self.drives()
            for number, drive in enumerate(found, 1):
                print(f"  {number}. {describe(drive)}")
            answer = ask("Drive number (Enter to search again, q to quit)" if found
                         else "No USB drive found. Plug one in and press Enter (q to quit)")
            if answer.lower() == "q":
                raise Stop("no drive chosen")
            if answer.isdigit() and 0 < int(answer) <= len(found):
                return Path(found[int(answer) - 1]["path"])

    def confirm(self, text):
        print("\n" + text)
        return ask("Continue? (y/n)", "n").lower().startswith("y")


class WindowUI:
    def __init__(self, drives=removable_drives):
        self.drives = drives
        import tkinter
        from tkinter import messagebox
        self.tk, self.messagebox = tkinter, messagebox
        self.root = tkinter.Tk()
        self.root.withdraw()

    def pick_drive(self):
        tk, found, chosen = self.tk, [], []
        window = tk.Toplevel(self.root)
        window.title("Gen5W Region Kit - choose the USB drive")
        window.attributes("-topmost", True)
        tk.Label(window, text="Plug in the drive you use in the car, then select it.").pack(padx=12, pady=8)
        box = tk.Listbox(window, width=60, height=6)
        box.pack(padx=12)

        def refresh():
            found[:] = self.drives()
            box.delete(0, "end")
            for drive in found:
                box.insert("end", describe(drive))
            if len(found) == 1:
                box.selection_set(0)

        def use():
            if box.curselection():
                chosen.append(found[box.curselection()[0]]["path"])
                window.destroy()

        row = tk.Frame(window)
        row.pack(pady=8)
        for text, action in (("Refresh", refresh), ("Use this drive", use), ("Cancel", window.destroy)):
            tk.Button(row, text=text, command=action).pack(side="left", padx=6)
        refresh()
        self.root.wait_window(window)
        if not chosen:
            raise Stop("no drive chosen")
        return Path(chosen[0])

    def confirm(self, text):
        return self.messagebox.askokcancel("Confirm", text, default="cancel", parent=self.root)


def make_ui():
    try:
        return WindowUI()
    except Exception as e:  # no tkinter or no display: the console list does the same job
        print(f"(no window available: {e})")
        return ConsoleUI()
