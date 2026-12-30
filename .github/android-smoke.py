"""Verify the packaged Android app on the disposable CI emulator."""
from pathlib import Path
import re
import subprocess
import time
from xml.etree import ElementTree

PACKAGE = "app.momently"
RESOURCES = Path(__file__).resolve().parents[1] / "shared/src/commonMain/composeResources"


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


def capture(screen):
    data = adb("exec-out", "screencap", "-p")
    if not data.startswith(b"\x89PNG\r\n\x1a\n"):
        raise RuntimeError(f"Invalid screenshot for {screen}")
    with open(f"android-{screen}.png", "wb") as image:
        image.write(data)
    return int.from_bytes(data[20:24], "big")  # PNG IHDR height, in adb input pixels.


def vault_labels(name):
    return tuple(
        ElementTree.parse(RESOURCES / locale / "vault.xml").findtext(f"string[@name='{name}']")
        for locale in ("values", "values-zh")
    )


def verify_vault():
    tap(wait_for("Import and export", "归档导入与导出", scroll=True))
    wait_for("Backup and restore", "备份与恢复")
    tap(wait_for(*vault_labels("vault_open")))
    wait_for(*vault_labels("vault_back"))
    height = capture("vault-header")
    toggle = ("Encrypt with a password", "使用密码加密")
    left, top, right, bottom = bounds(wait_for(*toggle, scroll=True))
    # UI Automator can report an entire paragraph when only one line is visible.
    # Leave room below the toggle for both disclosures on a short display.
    y = (top + bottom) // 2
    if y > height // 2:
        x = str((left + right) // 2)
        adb("shell", "input", "swipe", x, str(y), x, str(height // 3), "800")
    # The hint and warning are mutually exclusive. Verify the visible state even
    # when Compose exposes the checkbox and its text as separate accessibility nodes.
    wait_for(*vault_labels("vault_password_hint"))
    capture("vault-encrypted")
    tap(wait_for(*toggle))
    wait_for(*vault_labels("vault_plain"))
    capture("vault-plaintext-warning")
    # Leave without creating a backup, saving credentials or enabling a schedule.
    adb("shell", "input", "keyevent", "BACK")
    wait_for("Backup and restore", "备份与恢复")
    adb("shell", "input", "keyevent", "BACK")
    wait_for("Settings", "设置")


def verify():
    wait_for("Add your first movie", "添加第一部电影")
    capture("movies")
    # Verify that each tab opens its own collection, even when all four are empty.
    for labels, action, name in [
        (("Games", "游戏"), ("Add game", "添加游戏"), "games"),
        (("Series", "TV series", "剧集"), ("Add series", "添加剧集"), "series"),
        (("Music", "音乐"), ("Add song", "添加歌曲"), "music"),
    ]:
        tap(wait_for(*labels))
        wait_for(*action)
        capture(name)
    tap(wait_for("Movies", "电影"))
    wait_for("Add your first movie", "添加第一部电影")
    tap(wait_for("Settings", "设置"))
    wait_for("Color mode", "颜色模式")
    capture("settings")
    tap(wait_for("Font and size", "字体与字号", scroll=True))
    wait_for("Stitch · 100%")
    tap(wait_for("120%"))
    wait_for("Stitch · 120%")
    capture("font-preview")
    tap(wait_for("100%"))
    wait_for("Stitch · 100%")
    adb("shell", "input", "keyevent", "BACK")
    wait_for("Settings", "设置")
    verify_vault()
    tap(wait_for("Servers", "服务器", scroll=True))
    wait_for("Media servers", "媒体服务器")
    tap(wait_for("Add server", "添加服务器"))
    wait_for("Jellyfin")
    capture("server-form")
    adb("shell", "input", "keyevent", "BACK")
    wait_for("Media servers", "媒体服务器")


if __name__ == "__main__":
    try:
        verify()
    except Exception:
        with open("android-failure.png", "wb") as screenshot:
            screenshot.write(adb("exec-out", "screencap", "-p"))
        raise
