"""Check the packaged launcher and its first-run database on a clean desktop."""
import argparse
from contextlib import closing
import os
from pathlib import Path
import sqlite3
import subprocess
import sys
import tempfile
import time

IMAGE = Path(__file__).resolve().parents[1] / "desktopApp/build/compose/binaries/main/app"
TARGETS = {
    "linux": ("Momently/bin/Momently", "data/momently"),
    "darwin": ("Momently.app/Contents/MacOS/Momently", "Library/Application Support/Momently"),
    "win32": ("Momently/Momently.exe", "local/Momently"),
}


def visible_window(pid, deadline):
    # Query only window metadata. Screen recording and accessibility grants are unnecessary.
    if sys.platform == "linux":
        owner = subprocess.run(
            ["xprop", "-name", "Momently", "_NET_WM_PID"], capture_output=True, text=True, timeout=5
        )
        if owner.returncode or owner.stdout.strip().split()[-1:] != [str(pid)]:
            return False
        info = subprocess.run(["xwininfo", "-name", "Momently"], capture_output=True, text=True, timeout=5)
        return "Map State: IsViewable" in info.stdout
    if sys.platform == "win32":
        # JDK 21 jpackage can relaunch itself as a direct child after initializing PATH.
        probe = f"""
            $ids = @({pid}) + @(Get-CimInstance Win32_Process -Filter 'ParentProcessId = {pid}' |
                                Select-Object -ExpandProperty ProcessId)
            foreach ($app in (Get-Process -Id $ids -ErrorAction SilentlyContinue)) {{
                if ($app.MainWindowHandle -and $app.MainWindowTitle -eq 'Momently' -and $app.Responding) {{ exit 0 }}
            }}
            exit 1
        """
        # Cold PowerShell/CIM startup can exceed one poll on a busy hosted runner.
        remaining = deadline - time.monotonic()
        if remaining <= 0:
            return False
        try:
            result = subprocess.run(
                ["powershell.exe", "-NoProfile", "-NonInteractive", "-Command", probe],
                timeout=min(15, remaining),
            )
        except subprocess.TimeoutExpired:
            print("Windows window probe timed out. Checking again within the startup deadline.", flush=True)
            return False
        return result.returncode == 0
    # macOS hides window titles from processes without screen recording access.
    probe = """
        import Foundation
        import CoreGraphics
        let windows = CGWindowListCopyWindowInfo([.optionOnScreenOnly, .excludeDesktopElements],
                                                 kCGNullWindowID) as? [[String: Any]] ?? []
        let ready = windows.contains { w in
            guard w[kCGWindowOwnerPID as String] as? Int == PID_VALUE,
                  w[kCGWindowLayer as String] as? Int == 0,
                  let rect = w[kCGWindowBounds as String] as? [String: Double] else { return false }
            return (rect["Width"] ?? 0) > 100 && (rect["Height"] ?? 0) > 100
        }
        print(ready)
    """.replace("PID_VALUE", str(pid))
    return subprocess.check_output(["swift", "-e", probe], text=True, timeout=45).strip() == "true"


def check_library(path):
    with closing(sqlite3.connect(path.as_uri() + "?mode=ro", uri=True, timeout=2)) as db:
        version = db.execute("PRAGMA user_version").fetchone()[0]
        if version < 1:
            return False
        for table in ("movie", "game_entry", "tv_series", "music_song"):
            if db.execute(f"SELECT 1 FROM {table} LIMIT 1").fetchone():
                raise RuntimeError("Expected an empty first-run library")
        if db.execute("PRAGMA quick_check").fetchall() != [("ok",)]:
            raise RuntimeError("First-run database integrity check failed")
        return True


def launch(home, app_dir=None):
    image, data = TARGETS[sys.platform]
    database = home / data / "momently.db"
    # The packaged JVM reads user.home on macOS, LOCALAPPDATA on Windows and XDG on Linux.
    env = os.environ.copy()
    for name in ("_JAVA_OPTIONS", "JDK_JAVA_OPTIONS", "MOMENTLY_DATA_DIR"):
        env.pop(name, None)
    env.update(
        HOME=str(home), USERPROFILE=str(home), LOCALAPPDATA=str(home / "local"),
        APPDATA=str(home / "roaming"), XDG_DATA_HOME=str(home / "data"),
        XDG_CACHE_HOME=str(home / "cache"), XDG_CONFIG_HOME=str(home / "config"),
        JAVA_TOOL_OPTIONS=f'"-Duser.home={home.as_posix()}" "-Djava.util.prefs.userRoot={home.as_posix()}"',
    )
    launcher = IMAGE / image if app_dir is None else app_dir / Path(image).name
    process = subprocess.Popen([str(launcher)], cwd=home, env=env)
    try:
        deadline = time.monotonic() + 90
        while time.monotonic() < deadline:
            if process.poll() is not None:
                raise RuntimeError(f"Desktop launcher exited early with code {process.returncode}")
            if database.is_file() and check_library(database) and visible_window(process.pid, deadline):
                time.sleep(2)
                if process.poll() is None and visible_window(process.pid, deadline):
                    print("Momently ready: visible window, initialized empty library and SQLite quick_check passed")
                    return
            time.sleep(0.5)
        raise TimeoutError(f"Desktop app did not become ready. Isolated database exists: {database.is_file()}")
    finally:
        if process.poll() is None:
            process.terminate()
            try:
                process.wait(timeout=10)
            except subprocess.TimeoutExpired:
                process.kill()
                process.wait(timeout=5)


def cleanup(directory):
    # A Direct3D shader cache can stay open briefly after the Windows launcher exits.
    for attempt in range(21):
        try:
            directory.cleanup()
            return
        except PermissionError as error:
            if sys.platform != "win32" or getattr(error, "winerror", None) != 32 or attempt == 20:
                raise
            time.sleep(0.5)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--app-dir", type=Path, help="Directory containing an extracted launcher")
    args = parser.parse_args()
    directory = tempfile.TemporaryDirectory(prefix="momently-smoke-")
    try:
        launch(Path(directory.name).resolve(), args.app_dir)
    finally:
        cleanup(directory)
