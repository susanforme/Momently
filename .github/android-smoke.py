"""Verify the packaged Android app on the disposable CI emulator."""
import os
from pathlib import Path
import re
import subprocess
import time
from xml.etree import ElementTree
from zipfile import ZipFile

PACKAGE = "app.momently"
ROOT = Path(__file__).resolve().parents[1]
RESOURCES = ROOT / "shared/src/commonMain/composeResources"


def verify_launcher():
    # CI installs this exact debug APK. Also allow a standalone UI run with adb alone.
    apk = ROOT / "androidApp/build/outputs/apk/debug/androidApp-debug.apk"
    sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
    if not sdk or not apk.is_file():
        if os.environ.get("GITHUB_ACTIONS") == "true":
            raise AssertionError("Missing Android SDK or debug APK")
        return
    aapt = Path(sdk) / "build-tools/36.0.0" / ("aapt.exe" if os.name == "nt" else "aapt")
    badging = subprocess.check_output([aapt, "dump", "badging", apk], text=True, timeout=30)
    icon = "res/mipmap-anydpi-v26/ic_launcher.xml"
    if not any(line.startswith("application:") and f"icon='{icon}'" in line for line in badging.splitlines()):
        raise AssertionError("The installed build does not use the adaptive launcher icon")
    with ZipFile(apk) as archive:
        files = archive.namelist()
        for density in ("mdpi", "hdpi", "xhdpi", "xxhdpi", "xxxhdpi"):
            if not any(re.fullmatch(rf"res/mipmap-{density}(?:-v[0-9]+)?/ic_launcher\.png", f) for f in files):
                raise AssertionError(f"Missing {density} launcher icon")
        if not any(f.endswith("/ic_launcher_foreground.png") for f in files):
            raise AssertionError("Missing adaptive foreground")
    print("Verified adaptive launcher icon and five density variants", flush=True)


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


def labels(file, name):
    return tuple(
        ElementTree.parse(RESOURCES / locale / f"{file}.xml").findtext(f"string[@name='{name}']")
        for locale in ("values", "values-zh")
    )


def verify_vault():
    tap(wait_for(*labels("vault", "vault_open")))
    wait_for(*labels("vault", "vault_back"))
    height = capture("vault-header")
    toggle = labels("protection", "protection_encrypt")
    left, top, right, bottom = bounds(wait_for(*toggle, scroll=True))
    # UI Automator can report an entire paragraph when only one line is visible.
    # Leave room below the toggle for both disclosures on a short display.
    y = (top + bottom) // 2
    if y > height // 2:
        x = str((left + right) // 2)
        adb("shell", "input", "swipe", x, str(y), x, str(height // 3), "800")
    # The hint and warning are mutually exclusive. Verify the visible state even
    # when Compose exposes the checkbox and its text as separate accessibility nodes.
    wait_for(*labels("vault", "vault_password_hint"))
    capture("vault-encrypted")
    tap(wait_for(*toggle))
    wait_for(*labels("vault", "vault_plain"))
    capture("vault-plaintext-warning")
    # Leave without creating a backup, saving credentials or enabling a schedule.
    adb("shell", "input", "keyevent", "BACK")
    wait_for(*labels("backup", "backup_title"))


def verify_backup():
    files = labels("appearance", "appearance_files")
    tap(wait_for(*files, scroll=True))
    wait_for(*labels("backup", "backup_title"))
    wait_for(*labels("backup_actions", "backup_method"))
    capture("backup-home")
    verify_vault()

    # Scroll to each section's explanatory text so the preceding rows are in view.
    # Never tap import or export actions on the emulator.
    wait_for(*labels("backup_actions", "backup_mobile_restore"), scroll=True)
    wait_for(*labels("backup", "backup_open"))
    capture("backup-files")
    wait_for(*labels("backup_actions", "backup_mobile_sheets"), scroll=True)
    wait_for(*labels("backup_actions", "backup_mobile_xlsx"))
    wait_for(*labels("backup_actions", "backup_mobile_csv"))
    capture("backup-sheets")

    # Settings is also a persistent bottom tab. Its label alone cannot prove we returned.
    adb("shell", "input", "keyevent", "BACK")
    wait_for(*labels("appearance", "appearance_theme"))
    tap(wait_for(*files, scroll=True))
    wait_for(*labels("backup", "backup_title"))
    tap(wait_for(*labels("shell", "shell_modules")))
    wait_for("Add your first movie", "添加第一部电影")
    tap(wait_for(*labels("shell", "shell_settings")))
    wait_for(*labels("appearance", "appearance_theme"))


def verify():
    verify_launcher()
    wait_for("Add your first movie", "添加第一部电影")
    capture("movies")
    # Verify that each tab opens its own collection, even when all four are empty.
    for category, action, name in [
        (("Games", "游戏"), ("Add game", "添加游戏"), "games"),
        (("Series", "TV series", "剧集"), ("Add series", "添加剧集"), "series"),
        (("Music", "音乐"), ("Add song", "添加歌曲"), "music"),
    ]:
        tap(wait_for(*category))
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
    verify_backup()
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
