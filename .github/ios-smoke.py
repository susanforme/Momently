"""Check the installed simulator bundle and its SQLDelight library."""
from contextlib import closing
import os
from pathlib import Path
import plistlib
import sqlite3
import sys
import time


def verify_icon(bundle):
    info = plistlib.loads((bundle / "Info.plist").read_bytes())
    if info.get("CFBundleIdentifier") != "app.momently":
        raise RuntimeError("Unexpected iOS app bundle")
    primary = info.get("CFBundleIcons", {}).get("CFBundlePrimaryIcon", {})
    name = primary.get("CFBundleIconName") or info.get("CFBundleIconName")
    if name != "AppIcon":
        raise RuntimeError("The installed iOS app does not select AppIcon")
    # Depending on the Xcode target, actool may emit loose PNGs or a compiled catalog.
    catalog = bundle / "Assets.car"
    if catalog.is_file() and catalog.stat().st_size:
        print("Verified iOS AppIcon configuration and compiled asset catalog")
        return
    for entry in primary.get("CFBundleIconFiles", []):
        for icon in bundle.glob(Path(entry).stem + "*.png"):
            if icon.read_bytes().startswith(b"\x89PNG\r\n\x1a\n"):
                print("Verified iOS AppIcon configuration and packaged PNG")
                return
    raise RuntimeError("Missing iOS icon assets")


def ready(database):
    # A read-only connection cannot create the expected file if the app failed to start.
    with closing(sqlite3.connect(database.as_uri() + "?mode=ro", uri=True, timeout=2)) as db:
        tables = {row[0] for row in db.execute("SELECT name FROM sqlite_master WHERE type='table'")}
        if not {"movie", "game_entry", "tv_series", "music_song"}.issubset(tables):
            return False
        if db.execute("PRAGMA user_version").fetchone()[0] < 1:
            return False
        if db.execute("PRAGMA quick_check").fetchall() != [("ok",)] or db.execute("PRAGMA foreign_key_check").fetchone():
            raise RuntimeError("Invalid simulator library")
        return True


def wait_for_library(container, pid):
    deadline = time.monotonic() + 60
    while time.monotonic() < deadline:
        os.kill(pid, 0)
        for path in container.rglob("momently.db"):
            try:
                if ready(path):
                    print("iOS opened all four collections and passed SQLite checks")
                    return
            except sqlite3.OperationalError as error:
                if "locked" not in str(error):
                    raise
        time.sleep(1)
    raise TimeoutError("The app never initialized its library")


if __name__ == "__main__":
    verify_icon(Path(sys.argv[3]).resolve(strict=True))
    wait_for_library(Path(sys.argv[1]).resolve(strict=True), int(sys.argv[2]))
