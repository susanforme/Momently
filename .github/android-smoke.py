"""Verify the packaged Android app on the disposable CI emulator."""
import argparse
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


def accessible_label(value):
    # Compose merges the title and subtitle of a clickable row onto separate lines.
    # UI Automator may also collapse the spacing around inline separators.
    return re.sub(r"\s*·\s*", " · ", value.partition("\n")[0]).strip()


def wait_for(*labels, scroll=False):
    expected = {accessible_label(label) for label in labels}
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
        viewport_area = 0
        for node in root.iter("node"):
            if node.get("package") != PACKAGE:
                continue
            left, top, right, bottom = bounds(node)
            if right <= left or bottom <= top:
                continue
            # Nested horizontal controls can also be scrollable. Swipe the page itself.
            area = (right - left) * (bottom - top)
            if scroll and node.get("scrollable") == "true" and area > viewport_area:
                viewport = (left, top, right, bottom)
                viewport_area = area
            if any(accessible_label(node.get(key, "")) in expected for key in ("text", "content-desc")):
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
    values = tuple(
        ElementTree.parse(RESOURCES / locale / f"{file}.xml").findtext(f"string[@name='{name}']")
        for locale in ("values", "values-zh")
    )
    if not all(values):
        raise AssertionError(f"Missing localized string {file}/{name}")
    return values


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
    wait_for(*labels("backup_actions", "backup_method"), scroll=True)


def wait_for_settings():
    # "Settings" is also a persistent navigation tab. Use the home header and
    # first section, which stay above the fold even if the theme row moves down.
    wait_for(*labels("settings_stitch", "stitch_settings_backup"))
    wait_for(*labels("settings_stitch", "stitch_settings_display"))


def verify_backup():
    wait_for(*labels("appearance", "appearance_local"), scroll=True)
    files = labels("appearance", "appearance_files")
    tap(wait_for(*files, scroll=True))
    wait_for(*labels("backup", "backup_title"))
    wait_for(*labels("home_preferences", "snapshot_title"))
    wait_for(*labels("home_preferences", "snapshot_local"))
    wait_for(*labels("snapshot_options", "snapshot_frequency"))
    capture("backup-home")
    # A new timer must open encrypted setup, never write a plan on the first tap.
    tap(wait_for(*labels("home_preferences", "snapshot_local")))
    wait_for(*labels("vault", "vault_password_hint"), scroll=True)
    tap(wait_for(*labels("movies", "cancel_label")))
    wait_for(*labels("home_preferences", "snapshot_local"))
    verify_vault()

    # Compact rows expose their explanations as state descriptions. Follow the
    # visible headings and actions in order without opening a file picker.
    wait_for(*labels("backup_actions", "backup_mobile_json"), scroll=True)
    wait_for(*labels("backup_actions", "backup_mobile_choose"), scroll=True)
    wait_for(*labels("backup", "backup_restore_title"), scroll=True)
    wait_for(*labels("backup", "backup_open"), scroll=True)
    capture("backup-files")
    wait_for(*labels("csv", "csv_title"), scroll=True)
    wait_for(*labels("backup_actions", "backup_mobile_xlsx"), scroll=True)
    wait_for(*labels("backup_actions", "backup_mobile_csv"), scroll=True)
    capture("backup-sheets")
    wait_for(*labels("complete", "complete_title"), scroll=True)
    wait_for(*labels("complete", "complete_save"), scroll=True)
    wait_for(*labels("complete", "complete_open"), scroll=True)
    capture("backup-archive")

    # Settings is also a persistent bottom tab. Its label alone cannot prove we returned.
    adb("shell", "input", "keyevent", "BACK")
    wait_for_settings()
    tap(wait_for(*files, scroll=True))
    # The settings row and backup header have the same title.
    wait_for(*labels("backup_actions", "backup_method"), scroll=True)
    tap(wait_for(*labels("shell", "shell_modules")))
    wait_for(*labels("movies", "add_first_movie"))
    tap(wait_for(*labels("shell", "shell_settings")))
    wait_for_settings()


def wait_for_movie_results():
    # UnifiedAdd renders the enabled providers in the same heading as the result label.
    # A clean installation should expose both default movie providers in priority order.
    return wait_for(*(f"{title} · TMDB · Wikidata" for title in labels("data_add", "add_remote")))


def verify_library():
    first_movie = labels("movies", "add_first_movie")
    wait_for(*first_movie)
    capture("movies")
    tap(wait_for(*first_movie))
    wait_for_movie_results()
    wait_for(*labels("data_add", "add_start"))
    capture("add-movie-search")
    tap(wait_for(*labels("data_add", "add_hand")))
    wait_for(*labels("movies", "movie_title"))
    wait_for(*labels("data_add", "add_join"), scroll=True)
    capture("add-movie")
    tap(wait_for(*labels("data_add", "add_back")))
    wait_for(*labels("data_add", "add_hand"))
    tap(wait_for(*labels("servers", "server_up")))
    wait_for(*first_movie)

    # Verify that each tab opens its own collection, even when all four are empty.
    for category, action, name in [
        (labels("shelf", "category_game"), labels("games", "game_add"), "games"),
        (labels("shell", "shell_tv"), labels("series", "series_add"), "series"),
        (labels("shelf", "category_music"), labels("shelves_stitch", "stitch_album_add"), "music"),
    ]:
        tap(wait_for(*category))
        wait_for(*action)
        capture(name)
    tap(wait_for(*labels("music_library", "music_songs")))
    wait_for(*labels("music", "music_add"))
    capture("music-songs")
    tap(wait_for(*labels("music_library", "music_albums")))
    wait_for(*labels("music_library", "music_no_albums"))
    tap(wait_for(*labels("shelf", "category_movie")))
    wait_for(*first_movie)


def verify_display():
    tap(wait_for(*labels("shell", "shell_settings")))
    wait_for_settings()
    capture("settings")

    # The settings tab bar opens search over the current page. Tap the overlay's own back control
    # because a system Back event can be consumed by the soft keyboard.
    tap(wait_for(*labels("shelf", "library_search")))
    wait_for(*labels("search_filters", "query_start"))
    capture("settings-search")
    tap(wait_for(*labels("shell", "shell_back")))
    wait_for_settings()

    # Verify both sheets without changing the emulator locale or defaults.
    for resource, key, default_file, default_key, screen in (
        ("language", "language_app", "appearance", "appearance_system", "language"),
        ("settings_stitch", "stitch_settings_metadata_language", "home_preferences", "home_metadata_auto", "metadata-language"),
    ):
        tap(wait_for(*labels(resource, key)))
        wait_for(*labels(default_file, default_key))
        wait_for("简体中文")
        wait_for("English")
        capture(screen)
        tap(wait_for(*labels("metadata", "metadata_close")))
        wait_for_settings()

    wait_for(*labels("record_preferences", "records_relative_time"), scroll=True)
    wait_for(*labels("record_preferences", "records_rating_scale"), scroll=True)


def verify_fonts():
    wait_for(*labels("appearance", "appearance_theme"), scroll=True)
    tap(wait_for(*labels("fonts", "font_title"), scroll=True))
    wait_for(*labels("fonts", "font_done"))
    family = labels("fonts", "font_stitch")
    normal = tuple(f"{name} · 100%" for name in family)
    wait_for(*normal)
    tap(wait_for("120%"))
    wait_for(*(f"{name} · 120%" for name in family))
    capture("font-preview")
    tap(wait_for("100%"))
    wait_for(*normal)
    adb("shell", "input", "keyevent", "BACK")
    wait_for(*labels("appearance", "appearance_theme"))


def wait_for_server_index():
    # Wait for the fixed header before scrolling a new page.
    wait_for(*labels("home_preferences", "home_sources_title"))
    wait_for(*labels("servers", "server_back"))
    wait_for(*labels("servers", "server_title"), scroll=True)
    wait_for(*labels("servers", "server_empty"), scroll=True)


def verify_sources():
    wait_for(*labels("home_preferences", "home_sources_title"), scroll=True)
    capture("settings-sources")
    # The home entry and the provider subpage no longer use the same label.
    tap(wait_for(*labels("home_preferences", "home_provider_title"), scroll=True))
    wait_for(*labels("servers", "server_up"))
    wait_for(*labels("settings_stitch", "stitch_settings_sources"))
    wait_for(*labels("data_add", "data_auto"), scroll=True)
    wait_for(*labels("tmdb", "tmdb_connect"), scroll=True)
    capture("providers")
    for category in ("movie", "game", "series", "music"):
        wait_for(*labels("shelf", f"category_{category}"), scroll=True)
    capture("provider-categories")
    adb("shell", "input", "keyevent", "BACK")
    wait_for_settings()

    tap(wait_for(*labels("settings_stitch", "stitch_settings_source_settings"), scroll=True))
    wait_for_server_index()
    capture("servers")
    tap(wait_for(*labels("storage_sources", "sync_sources_title"), scroll=True))
    wait_for(*labels("servers", "server_up"))
    wait_for(*labels("storage_sources", "sync_artwork_title"), scroll=True)
    wait_for(*labels("source_status", "source_catalog_title"), scroll=True)
    capture("server-sources")
    tap(wait_for(*labels("servers", "server_up")))
    wait_for_server_index()
    # The compact header button differs from the full-width row below the account list.
    wait_for(*labels("settings_stitch", "stitch_settings_server_add"), scroll=True)
    tap(wait_for(*labels("settings_stitch", "stitch_settings_add")))
    wait_for("Jellyfin")
    wait_for("Emby")
    wait_for(*labels("servers", "server_address"), scroll=True)
    capture("server-form")
    # Dismiss the untouched form. No sign-in, network request or account creation.
    adb("shell", "input", "keyevent", "BACK")
    wait_for_server_index()
    adb("shell", "input", "keyevent", "BACK")
    wait_for_settings()


def verify(optimized):
    # R8 shortens the paths verified by the debug launcher check.
    if not optimized:
        verify_launcher()
    verify_library()
    # Traverse the home sections in order. The swipe helper only searches downwards.
    verify_display()
    verify_backup()
    verify_sources()
    verify_fonts()


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--optimized", action="store_true")
    options = parser.parse_args()
    try:
        verify(options.optimized)
    except Exception:
        with open("android-failure.png", "wb") as screenshot:
            screenshot.write(adb("exec-out", "screencap", "-p"))
        raise
