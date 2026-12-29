"""Verify the packaged Android app on the disposable CI emulator."""
import re
import subprocess
import time
from xml.etree import ElementTree

PACKAGE = "app.momently"


def adb(*args):
    return subprocess.check_output(["adb", *args], timeout=15)


def bounds(node):
    return tuple(map(int, re.findall(r"-?\d+", node.attrib["bounds"])))


def wait_for(*labels, scroll=False):
    deadline = time.monotonic() + 60
    while time.monotonic() < deadline:
        try:
            adb("shell", "pidof", PACKAGE)
        except subprocess.CalledProcessError:
            print(adb("logcat", "-b", "crash", "-d").decode(errors="replace"))
            raise
        try:
            adb("shell", "uiautomator", "dump", "/sdcard/window.xml")
            root = ElementTree.fromstring(adb("exec-out", "cat", "/sdcard/window.xml"))
        except (ElementTree.ParseError, ValueError, subprocess.CalledProcessError, subprocess.TimeoutExpired):
            time.sleep(1)
            continue
        viewport = None
        for node in root.iter("node"):
            if node.get("package") != PACKAGE:
                continue
            left, top, right, bottom = bounds(node)
            if right <= left or bottom <= top:
                continue
            if scroll and node.get("scrollable") == "true":
                viewport = (left, top, right, bottom)
            # Compose can expose a clickable settings row as a title and subtitle on separate lines.
            if any(node.get(key, "").partition("\n")[0] in labels for key in ("text", "content-desc")):
                print("Found", labels[0], flush=True)
                return node
        if viewport is not None:
            # Search one short step at a time, within the settings scroll area.
            left, top, right, bottom = viewport
            middle = str((left + right) // 2)
            start = str(top + (bottom - top) * 3 // 4)
            end = str(top + (bottom - top) * 2 // 5)
            adb("shell", "input", "swipe", middle, start, middle, end, "600")
        time.sleep(1)
    raise AssertionError(f"Timed out waiting for {labels}")


def tap(node):
    left, top, right, bottom = bounds(node)
    adb("shell", "input", "tap", str((left + right) // 2), str((top + bottom) // 2))


def verify():
    wait_for("Add your first movie", "添加第一部电影")
    tap(wait_for("Settings", "设置"))
    wait_for("Color mode", "颜色模式")
    tap(wait_for("Servers", "服务器", scroll=True))
    wait_for("Media servers", "媒体服务器")
    tap(wait_for("Add server", "添加服务器"))
    wait_for("Jellyfin")
    adb("shell", "input", "keyevent", "BACK")
    wait_for("Media servers", "媒体服务器")


if __name__ == "__main__":
    try:
        verify()
    except Exception:
        with open("android-failure.png", "wb") as screenshot:
            screenshot.write(adb("exec-out", "screencap", "-p"))
        raise
