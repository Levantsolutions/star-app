#!/usr/bin/env python3
"""Timing on the CI emulator (.github/workflows/timing.yml): cold start and home-screen scrolling.

Before measuring, the app runs once so its startup profile is installed (ProfileInstaller), then Android compiles
it the way an app-store install would (`cmd package compile -m speed-profile`). Without a profile of the app's
own, only the libraries' profiles apply.
Cold start: `am start -W` after a force-stop, RUNS times; TotalTime is launch to first frame (Welcome).
Scrolling: opens the demo as Guardian of the River school by tapping the words on screen (uiautomator dump),
resets the frame statistics, swipes the home screen up and down, then reads `dumpsys gfxinfo`.
Prints a summary and writes it to timing.md. Standard library only; needs adb on PATH.
"""
import re
import statistics
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

PKG = "com.starucation.app.benchmark"
ACTIVITY = f"{PKG}/com.starucation.app.MainActivity"
RUNS = 10
SWIPES = 12


def adb(*args: str) -> str:
    return subprocess.run(["adb", *args], check=True, capture_output=True, text=True).stdout


def cold_start() -> list[int]:
    times = []
    for _ in range(RUNS):
        adb("shell", "am", "force-stop", PKG)
        time.sleep(1.5)
        out = adb("shell", "am", "start", "-W", "-n", ACTIVITY)
        m = re.search(r"TotalTime:\s*(\d+)", out)
        if m:
            times.append(int(m.group(1)))
        time.sleep(2)
    return times


def tap_text(text: str, tries: int = 10) -> None:
    for _ in range(tries):
        adb("shell", "uiautomator", "dump", "/sdcard/ui.xml")
        xml = adb("shell", "cat", "/sdcard/ui.xml")
        root = ET.fromstring(xml[xml.index("<"):])
        for node in root.iter("node"):
            if node.get("text", "").strip() == text or node.get("content-desc", "").strip() == text:
                x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.get("bounds", "")))
                adb("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))
                time.sleep(1.5)
                return
        time.sleep(1.5)
    sys.exit(f"Could not find '{text}' on screen")


def scrolling() -> dict[str, str]:
    adb("shell", "am", "force-stop", PKG)
    adb("shell", "am", "start", "-W", "-n", ACTIVITY)
    time.sleep(2)
    for text in ("Explore a demo school", "Starucation River School", "Guardian"):
        tap_text(text)
    time.sleep(3)
    size = re.search(r"(\d+)x(\d+)", adb("shell", "wm", "size")).groups()
    w, h = int(size[0]), int(size[1])
    adb("shell", "dumpsys", "gfxinfo", PKG, "reset")
    for i in range(SWIPES):
        top, bottom = int(h * 0.3), int(h * 0.75)
        a, b = (bottom, top) if i % 2 == 0 else (top, bottom)
        adb("shell", "input", "swipe", str(w // 2), str(a), str(w // 2), str(b), "250")
        time.sleep(0.6)
    info = adb("shell", "dumpsys", "gfxinfo", PKG)
    keys = ["Total frames rendered", "Janky frames", "50th percentile", "90th percentile", "95th percentile", "99th percentile"]
    found = {}
    for k in keys:
        m = re.search(rf"{re.escape(k)}:\s*([^\n]+)", info)
        found[k] = m.group(1).strip() if m else "n/a"
    return found


def compile_like_a_store_install() -> None:
    adb("shell", "am", "start", "-W", "-n", ACTIVITY)
    time.sleep(10)
    adb("shell", "am", "force-stop", PKG)
    adb("shell", "cmd", "package", "compile", "-f", "-m", "speed-profile", PKG)


def main() -> None:
    adb("shell", "settings", "put", "global", "window_animation_scale", "1")
    adb("shell", "settings", "put", "global", "transition_animation_scale", "1")
    adb("shell", "settings", "put", "global", "animator_duration_scale", "1")
    compile_like_a_store_install()
    starts = cold_start()
    frames = scrolling()
    lines = ["## Timing on the CI emulator", ""]
    if starts:
        lines += [
            f"Cold start to first frame, {len(starts)} runs (ms): median {statistics.median(starts):.0f}, "
            f"min {min(starts)}, max {max(starts)}; all: {', '.join(map(str, starts))}",
        ]
    lines += ["", f"Home scrolling, {SWIPES} swipes (dumpsys gfxinfo):"]
    lines += [f"- {k}: {v}" for k, v in frames.items()]
    text = "\n".join(lines)
    print(text)
    with open("timing.md", "w", encoding="utf-8") as f:
        f.write(text + "\n")


if __name__ == "__main__":
    main()
