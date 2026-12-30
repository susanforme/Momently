"""Inspect actual payloads, independently of Gradle's file names and split metadata."""
from pathlib import Path
import platform
import sys
from zipfile import ZipFile

from release_plan import ANDROID_ABIS

DESKTOP = {
    "linux-x64": ("Linux/x86_64/libsqlitejdbc.so", "linux-x86-64/libjnidispatch.so", "libskiko-linux-x64.so"),
    "windows-x64": ("Windows/x86_64/sqlitejdbc.dll", "win32-x86-64/jnidispatch.dll", "skiko-windows-x64.dll"),
    "macos-x64": ("Mac/x86_64/libsqlitejdbc.dylib", "darwin-x86-64/libjnidispatch.jnilib", "libskiko-macos-x64.dylib"),
    "macos-arm64": ("Mac/aarch64/libsqlitejdbc.dylib", "darwin-aarch64/libjnidispatch.jnilib", "libskiko-macos-arm64.dylib"),
}
NATIVE = (".so", ".dll", ".dylib", ".a", ".jnilib")
# ELF class and e_machine. All four Android ABIs are little-endian.
ELF = {"arm64-v8a": (2, 183), "armeabi-v7a": (1, 40), "x86_64": (2, 62), "x86": (1, 3)}


def desktop(target, image):
    if target == "host":
        os = {"win32": "windows", "darwin": "macos", "linux": "linux"}[sys.platform]
        cpu = {"x86_64": "x64", "amd64": "x64", "arm64": "arm64", "aarch64": "arm64"}[platform.machine().lower()]
        target = f"{os}-{cpu}"
    sqlite, jna, skiko = DESKTOP[target]
    expected = ["org/sqlite/native/" + sqlite, "com/sun/jna/" + jna, skiko]
    actual = []
    for jar in image.rglob("*.jar"):
        with ZipFile(jar) as archive:
            for entry in archive.infolist():
                if entry.filename.endswith(NATIVE) and entry.file_size:
                    actual.append(entry.filename)
    for file in image.rglob("*skiko-*"):
        if file.name.endswith(NATIVE) and file.stat().st_size:
            actual.append(file.name)
    if sorted(actual) != sorted(expected):
        raise ValueError(f"{target}: expected {expected}, found {actual}")
    print(f"{target}: only target SQLite, JNA and Skiko binaries")


def android(target, package):
    prefix = "base/" if target == "bundle" else ""
    expected = set(ANDROID_ABIS) if target in ("bundle", "universal") else {target}
    abis = set()
    with ZipFile(package) as archive:
        files = [e.filename for e in archive.infolist() if e.file_size]
        for entry in archive.infolist():
            if not entry.filename.startswith(prefix + "lib/") or not entry.filename.endswith(".so"):
                continue
            abi = entry.filename[len(prefix):].split("/")[1]
            with archive.open(entry) as library:
                header = library.read(20)
            if (len(header) != 20 or header[:4] != b"\x7fELF" or header[5] != 1 or
                    ELF.get(abi) != (header[4], int.from_bytes(header[18:20], "little"))):
                raise ValueError(f"Wrong ELF architecture in {entry.filename}")
            abis.add(abi)
    if abis != expected:
        raise ValueError(f"{package}: expected {expected}, found {abis}")
    for locale in ("values", "values-zh"):
        if not any(name.startswith(prefix + "assets/composeResources/") and
                   f"/{locale}/" in name and name.endswith(".cvr") for name in files):
            raise ValueError(f"Missing {locale} resources in {package}")
    print(f"{package.name}: {package.stat().st_size:,} bytes, {sorted(abis)}")


def mobile_store_sign_in(package):
    """Keep the QR flow on both mobile targets and OAuth desktop resources off them."""
    locales = set()

    def check(name, read):
        if not name.endswith((".cvr", ".dex", "/Momently", ".dylib")):
            return
        payload = read()
        if name.endswith(".cvr") and b"string|store_steam_sign_in|" in payload:
            locales.add(name.split("/")[-2])
        if any(marker in payload for marker in (
            b"string|store_epic_sign_in|", b"MOMENTLY_EPIC_CLIENT_", b"EpicAuthorization",
            b"library-service.live.use1a.on.epicgames.com", b"/epic/callback",
        )):
            raise ValueError(f"Desktop Epic login leaked into {name}")

    if package.is_dir():
        for file in package.rglob("*"):
            if file.is_file():
                check(file.as_posix(), file.read_bytes)
    else:
        with ZipFile(package) as archive:
            for name in archive.namelist():
                check(name, lambda: archive.read(name))
    if not {"values", "values-zh"} <= locales:
        raise ValueError(f"Missing localized Steam login in {package}")
    print("Verified mobile Steam login and desktop-only Epic integration")


if __name__ == "__main__":
    target, path = sys.argv[1:]
    if target == "mobile-stores":
        mobile_store_sign_in(Path(path))
    elif target in ("bundle", "universal", *ANDROID_ABIS):
        android(target, Path(path))
    else:
        desktop(target, Path(path))
