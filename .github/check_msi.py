"""Verify the Windows installer on an ephemeral Windows runner without installing it."""
import hashlib
import os
from pathlib import Path
import subprocess
import sys
from tempfile import TemporaryDirectory


def inventory(directory):
    files = {}
    for path in directory.rglob("*"):
        if path.is_file():
            with path.open("rb") as stream:
                files[path.relative_to(directory)] = hashlib.file_digest(stream, "sha256").digest()
    return files


def verify_image(source, extracted):
    expected = inventory(source)
    # WinMsiBundler omits the build manifest and writes PackageFile with the app name.
    expected.pop(Path("app/.jpackage.xml"), None)
    expected[Path("app/.package")] = hashlib.sha256(b"Momently").digest()
    actual = inventory(extracted)
    changed = [str(p) for p in expected.keys() | actual.keys() if expected.get(p) != actual.get(p)]
    if Path("Momently.exe") not in expected or changed:
        raise ValueError(f"MSI payload differs from application image: {sorted(changed)[:10]}")
    print(f"Verified {len(actual)} extracted files against the application image")


def check(msi, image, baseline=None):
    size = msi.stat().st_size
    if not size:
        raise ValueError("Empty Windows installer")
    print(f"Windows MSI: {size} bytes ({size / 2**20:.2f} MiB)")
    if baseline:
        original = baseline.stat().st_size
        if size >= original:
            raise ValueError(f"High compression failed to reduce the {original}-byte MSI")
        result = (f"Windows x64 MSI · {original:,} → {size:,} bytes "
                  f"({(original - size) / 2**20:.2f} MiB saved, {1 - size / original:.2%})")
        print(result)
        if os.environ.get("GITHUB_STEP_SUMMARY"):
            with open(os.environ["GITHUB_STEP_SUMMARY"], "a", encoding="utf-8") as summary:
                print(result, file=summary)

    with TemporaryDirectory(prefix="momently-msi-") as temp:
        subprocess.run(["msiexec.exe", "/a", msi.resolve(), "/qn", "/norestart",
                        f"TARGETDIR={temp}"], check=True, timeout=180)
        launcher, = Path(temp).rglob("Momently.exe")
        verify_image(image, launcher.parent)
        subprocess.run([sys.executable, Path(__file__).with_name("desktop-smoke.py"),
                        "--app-dir", launcher.parent], check=True, timeout=135)


if __name__ == "__main__":
    check(*(Path(arg) for arg in sys.argv[1:]))
