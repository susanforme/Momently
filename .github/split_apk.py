"""Filter an unsigned APK before signing, keeping the same R8 output as Play."""
from pathlib import Path
import subprocess
import sys
from tempfile import TemporaryDirectory
from zipfile import ZipFile

from check_package import android
from release_plan import ANDROID_ABIS


def payload(path, abi=None):
    with ZipFile(path) as archive:
        return sorted((e.filename, e.file_size, e.CRC, e.compress_type)
                      for e in archive.infolist() if not e.is_dir() and
                      (abi is None or not e.filename.startswith("lib/") or e.filename.startswith(f"lib/{abi}/")))


def split(source, target, abi, tools):
    if abi not in ANDROID_ABIS or source.resolve() == target.resolve():
        raise ValueError("Expected a supported ABI and a distinct output APK")
    android("universal", source)
    # AGP 9.1 cannot bundle multiple shrunk resource sets (Android issue 402800800).
    # Info-ZIP copies compressed entries verbatim. Restore alignment before signing.
    with TemporaryDirectory() as directory:
        filtered = Path(directory) / "filtered.apk"
        subprocess.run(["zip", "-q", "-d", source, "lib/*", "-x", f"lib/{abi}/*", "--out", filtered], check=True)
        subprocess.run([tools / "zipalign", "-f", "-P", "16", "4", filtered, target], check=True)
    android(abi, target)
    if payload(source, abi) != payload(target):
        raise ValueError(f"Unexpected payload change in {target}")


if __name__ == "__main__":
    source, target, abi, tools = sys.argv[1:]
    split(Path(source), Path(target), abi, Path(tools))
