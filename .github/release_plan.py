"""Build a release matrix and check all requested assets before publishing."""

import hashlib
import json
import os
import re
import shutil
import sys
from pathlib import Path

TARGETS = {
    "linux": [("linux-x64", "ubuntu-latest")],
    "windows": [("windows-x64", "windows-latest")],
    "macos": [("macos-x64", "macos-15-intel"), ("macos-arm64", "macos-15")],
    "android": [("android", "ubuntu-latest")],
    # The Intel runner has room for the optimized framework link. The archive
    # still targets an arm64 iPhone and is checked with lipo and vtool.
    "ios": [("ios-arm64", "macos-15-intel")],
}
ANDROID_ABIS = ("arm64-v8a", "armeabi-v7a", "x86_64", "x86")
FILES = {
    "linux-x64": ["linux-x64.deb"],
    "windows-x64": ["windows-x64.msi"],
    "macos-x64": ["macos-x64.dmg"],
    "macos-arm64": ["macos-arm64.dmg"],
    "ios-arm64": ["ios-arm64-unsigned.ipa"],
}


def plan(env):
    if env["GITHUB_REF_TYPE"] != "branch":
        raise ValueError("Select a branch under Use workflow from")
    version = env["VERSION"]
    if not re.fullmatch(r"(?:0|[1-9][0-9]{0,2})\.(?:0|[1-9][0-9]{0,2})\.(?:0|[1-9][0-9]{0,4})", version):
        raise ValueError("Use a numeric major.minor.patch version without leading zeroes")
    if any(value > limit for value, limit in zip(map(int, version.split(".")), (255, 255, 65535))):
        raise ValueError("Version exceeds MSI limits")
    run = int(env["GITHUB_RUN_NUMBER"])
    if not 0 < run < 2_100_000_000:
        raise ValueError("Build number out of range")
    mode = env["MODE"]
    if mode not in ("prerelease", "release", "draft", "artifacts"):
        raise ValueError("Invalid release mode")
    selected = [key for key in TARGETS if env[key.upper()] == "true"] or list(TARGETS)
    signed = env["SIGN_ANDROID"] == "true"
    if signed and ("android" not in selected or env["GITHUB_REF_NAME"] != env["DEFAULT_BRANCH"]):
        raise ValueError("Android signing requires Android on the default branch")
    if "android" in selected and env["GITHUB_REF_NAME"] == env["DEFAULT_BRANCH"]:
        configured = [env.get(key) == "true" for key in (
            "HAS_ANDROID_STORE", "HAS_ANDROID_STORE_PASSWORD", "HAS_ANDROID_ALIAS", "HAS_ANDROID_KEY_PASSWORD"
        )]
        if (signed or any(configured)) and not all(configured):
            raise ValueError("Incomplete Android signing secrets. Configure all four before publishing.")
        signed = all(configured)
    macos = env.get("MACOS_ARCH", "both")
    apks = env.get("ANDROID_APKS", "split")
    if macos not in ("both", "arm64", "x64") or apks not in ("split", "universal"):
        raise ValueError("Invalid architecture selection")
    items = [
        {"target": target, "runner": runner, "platform": platform}
        for platform in selected for target, runner in TARGETS[platform]
        if platform != "macos" or macos == "both" or target == f"macos-{macos}"
    ]
    for item in items:
        if item["platform"] == "android":
            item["apks"] = apks
    tag = f"v{version}" + (f"-preview.{run}" if mode in ("prerelease", "artifacts") else "")
    return {
        "sign_android": str(signed).lower(), "matrix": {"include": items},
        "version": version, "tag": tag, "build": str(run + 1),
    }


def assets(matrix, signed):
    for item in matrix["include"]:
        target = item["target"]
        if target == "android":
            suffix = "" if signed else "-test-signed"
            variants = [f"-{abi}" for abi in ANDROID_ABIS] if item["apks"] == "split" else [""]
            names = [f"android{variant}{suffix}.apk" for variant in variants]
            names.append(f"android{suffix}.aab")
        else:
            names = FILES[target]
        for name in names:
            yield target, "Momently-" + name


def collect(matrix, signed, tag, source, output):
    expected = list(assets(matrix, signed))
    paths = {source / ("binary-" + target) / name for target, name in expected}
    # download-artifact extracts a single matching artifact directly into path.
    if len(matrix["include"]) == 1 and not any(p.parent.is_dir() for p in paths):
        paths = {source / name for _, name in expected}
    actual = {p for p in source.rglob("*") if not p.is_dir()}
    if not paths or actual != paths:
        raise ValueError(f"Missing or unexpected release assets: {sorted(paths ^ actual)}")
    output.mkdir(exist_ok=False)
    sums = []
    for path in sorted(paths):
        if path.is_symlink() or not path.is_file() or not 0 < path.stat().st_size < 2**31:
            raise ValueError(f"Invalid release file: {path}")
        dest = output / path.name.replace("Momently-", f"Momently-{tag}-", 1)
        shutil.copyfile(path, dest)
        with dest.open("rb") as handle:
            digest = hashlib.file_digest(handle, "sha256").hexdigest()
        sums.append(f"{digest}  {dest.name}\n")
    (output / "SHA256SUMS").write_text("".join(sums), encoding="ascii")


if __name__ == "__main__":
    if sys.argv[1:] == ["plan"]:
        data = plan(os.environ)
        with open(os.environ["GITHUB_OUTPUT"], "a", encoding="utf-8") as out:
            for key, value in data.items():
                print(key, "=", json.dumps(value) if isinstance(value, dict) else value, sep="", file=out)
        print(data)
    elif sys.argv[1:] == ["collect"]:
        collect(json.loads(os.environ["MATRIX"]), os.environ["SIGN_ANDROID"] == "true",
                os.environ["TAG"], Path("incoming"), Path("bundle"))
    else:
        raise SystemExit("Use plan or collect")
