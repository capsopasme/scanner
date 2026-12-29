#!/usr/bin/env python3
"""Drives an installed build from the outside, the way a finger would.

The device tests run on the debug build. This covers what they cannot: the shrunk release build, where
a missing keep rule only shows once the code runs.
"""
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ElementTree
from pathlib import Path

PACKAGE = "com.capsopasme.scanner"


def adb(*arguments: str) -> str:
    return subprocess.run(["adb", *arguments], check=True, capture_output=True, text=True).stdout


def find(label: str):
    """The centre of the enabled element with this text or description, or None."""
    try:
        adb("shell", "uiautomator", "dump", "/data/local/tmp/ui.xml")
        tree = ElementTree.fromstring(adb("shell", "cat", "/data/local/tmp/ui.xml"))
    except (subprocess.CalledProcessError, ElementTree.ParseError):
        return None  # The screen was changing while it was read.
    for node in tree.iter("node"):
        if label in (node.get("text"), node.get("content-desc")) and node.get("enabled") == "true":
            left, top, right, bottom = map(int, re.findall(r"\d+", node.get("bounds")))
            return (left + right) // 2, (top + bottom) // 2
    return None


def wait_for(label: str, seconds: int = 90):
    deadline = time.monotonic() + seconds
    while time.monotonic() < deadline:
        if position := find(label):
            return position
        if not subprocess.run(["adb", "shell", "pidof", PACKAGE], capture_output=True).stdout.strip():
            sys.exit(f"The app is not running any more while waiting for “{label}”")
        time.sleep(1)
    sys.exit(f"“{label}” never appeared")


def wait_for_any(*labels: str, seconds: int = 90):
    deadline = time.monotonic() + seconds
    while time.monotonic() < deadline:
        if any(find(label) for label in labels):
            return
        time.sleep(1)
    sys.exit(f"None of {labels} appeared")


def tap(label: str):
    x, y = wait_for(label)
    adb("shell", "input", "tap", str(x), str(y))


def screenshot(folder: Path, name: str):
    picture = subprocess.run(["adb", "exec-out", "screencap", "-p"], check=True, capture_output=True).stdout
    (folder / f"{name}.png").write_bytes(picture)


def wait_for_document():
    """The emulator's camera shows no paper, so the corner editor may open first, as it should."""
    deadline = time.monotonic() + 90
    while time.monotonic() < deadline:
        if find("Share PDF"):
            return
        if find("Apply"):
            tap("Apply")
        time.sleep(1)
    sys.exit("The document never appeared")


def main():
    apk, output = sys.argv[1], Path(sys.argv[2])
    output.mkdir(parents=True, exist_ok=True)
    adb("install", "-r", apk)
    adb("shell", "pm", "grant", PACKAGE, "android.permission.CAMERA")
    adb("logcat", "-c")
    try:
        adb("shell", "am", "start", "-W", "-n", f"{PACKAGE}/.MainActivity")
        tap("Scan")
        # Automatic photos would race with the taps below.
        tap("Take photos automatically")
        wait_for("Scan this page")
        time.sleep(4)
        screenshot(output, "release-viewfinder")
        tap("Scan this page")
        wait_for_document()
        wait_for("Page 1 of 1")
        screenshot(output, "release-document")
        tap("Crop")
        wait_for("Apply")
        time.sleep(2)
        screenshot(output, "release-crop")
        tap("Whole photo")
        tap("Apply")
        wait_for("Page 1 of 1")
        tap("Enhance")
        wait_for("Apply")
        tap("B&W")
        time.sleep(2)
        screenshot(output, "release-enhance")
        tap("Apply")
        wait_for("Page 1 of 1")
        screenshot(output, "release-black-white")
        tap("More options")
        tap("Tags")
        tap("New tag")
        wait_for("Name")
        adb("shell", "input", "text", "Bills")
        tap("Save")
        wait_for("Bills")
        time.sleep(1)
        screenshot(output, "release-tags")
        adb("shell", "input", "keyevent", "BACK")
        tap("Page 1 of 1")
        # Blocks are no text, but it takes both networks to say so.
        wait_for_any("No text was found on this page.", "Copy text")
        screenshot(output, "release-reader")
        adb("shell", "input", "keyevent", "BACK")
        tap("Share PDF")
        time.sleep(5)
        screenshot(output, "release-share")
        if "ViewModel" in adb("logcat", "-d", "-s", "ScanViewModel:W", "DocumentViewModel:W", "CropViewModel:W", "EnhanceViewModel:W"):
            sys.exit("The app logged a failure")
        if "could not be read" in adb("logcat", "-d", "-s", "PageTexts:W"):
            sys.exit("The text of a page could not be read")
        if "Skipped a frame" in adb("logcat", "-d", "-s", "LiveOutlineDetector:W"):
            sys.exit("Live detection failed on some frames")
    except SystemExit:
        screenshot(output, "release-failed")
        raise
    finally:
        (output / "release-logcat.txt").write_text(adb("logcat", "-d", "-v", "time"))
    print("The release build scans, crops, enhances, tags, reads and shares.")


if __name__ == "__main__":
    main()
