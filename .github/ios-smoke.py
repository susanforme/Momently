"""Wait for the simulator host to open a usable SQLDelight library."""
from contextlib import closing
import os
from pathlib import Path
import sqlite3
import sys
import time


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
    wait_for_library(Path(sys.argv[1]).resolve(strict=True), int(sys.argv[2]))
