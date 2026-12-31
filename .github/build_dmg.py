"""Build and inspect the Finder window without capturing the runner's Finder state."""

import os
import sys
from pathlib import Path
from zipfile import ZipFile

POSITIONS = {"Momently.app": (120, 130), "Applications": (390, 130)}


def build(app, dest, work):
    from dmgbuild import build_dmg

    # Keep the JDK's two-resolution drag arrow and its original window geometry.
    background = work / "background.tiff"
    with ZipFile(Path(os.environ["JAVA_HOME"]) / "jmods/jdk.jpackage.jmod") as module:
        background.write_bytes(module.read("classes/jdk/jpackage/internal/resources/background_dmg.tiff"))
    version = os.environ["RELEASE_VERSION"]
    number = os.environ["RELEASE_BUILD"]
    arch = os.environ["TARGET"].split("-")[-1]
    dest.parent.mkdir(parents=True, exist_ok=True)
    build_dmg(str(dest), f"Momently {version} ({number}) {arch}", settings={
        "format": "UDZO",
        "filesystem": "APFS",
        "files": [str(app)],
        "symlinks": {"Applications": "/Applications"},
        "icon": str(app / "Contents/Resources/Momently.icns"),
        "background": str(background),
        "default_view": "icon-view",
        "window_rect": ((400, 328), (520, 340)),
        "icon_size": 128,
        "text_size": 12,
        "icon_locations": POSITIONS,
        "show_icon_preview": False,
        "show_item_info": False,
    })


def check(volume):
    from ds_store import DSStore

    if os.readlink(volume / "Applications") != "/Applications":
        raise ValueError("Invalid Applications link")
    with DSStore.open(str(volume / ".DS_Store"), "r") as store:
        settings = store["."]["icvp"]
        if settings["showIconPreview"] or settings["iconSize"] != 128 or settings["backgroundType"] != 2:
            raise ValueError("Incorrect Finder window settings")
        for item, location in POSITIONS.items():
            if tuple(store[item]["Iloc"]) != location:
                raise ValueError(f"Incorrect position for {item}")
    print("Mounted DMG: native icons, drag layout and Applications link verified")


if __name__ == "__main__":
    if sys.argv[1] == "check":
        check(Path(sys.argv[2]))
    elif sys.argv[1] == "build":
        build(*(Path(arg).resolve() for arg in sys.argv[2:]))
    else:
        raise SystemExit("Expected build or check")
