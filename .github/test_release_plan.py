import hashlib
import itertools
import tempfile
import unittest
from pathlib import Path

from release_plan import TARGETS, assets, collect, plan


def inputs(*selected, **overrides):
    values = dict(VERSION="0.1.0", MODE="prerelease", GITHUB_RUN_NUMBER="7",
                  GITHUB_REF_TYPE="branch", GITHUB_REF_NAME="main", DEFAULT_BRANCH="main",
                  SIGN_ANDROID="false")
    values.update({key.upper(): str(key in selected).lower() for key in TARGETS})
    return values | overrides


class ReleasePlan(unittest.TestCase):
    def test_all_combinations(self):
        for count in range(6):
            for selection in itertools.combinations(TARGETS, count):
                matrix = plan(inputs(*selection))["matrix"]
                targets = [item["target"] for item in matrix["include"]]
                expected = set(selection or TARGETS)
                self.assertEqual({item["platform"] for item in matrix["include"]}, expected)
                self.assertEqual(len(targets), len(expected) + int("macos" in expected))
                self.assertEqual(len(targets), len(set(targets)))

    def test_branch_version_and_signing(self):
        for version in ("v1.0", "1.2.3-test", "01.2.3", "1.0.3\nx", "1.2.65536", "256.0.0"):
            with self.assertRaises(ValueError):
                plan(inputs(VERSION=version))
        with self.assertRaises(ValueError):
            plan(inputs(GITHUB_REF_TYPE="tag"))
        with self.assertRaises(ValueError):
            plan(inputs("linux", SIGN_ANDROID="true"))
        with self.assertRaises(ValueError):
            plan(inputs(SIGN_ANDROID="true", GITHUB_REF_NAME="topic"))
        self.assertEqual(plan(inputs(GITHUB_REF_NAME="feature/new"))["tag"], "v0.1.0-preview.7")
        self.assertEqual(plan(inputs(MODE="release"))["tag"], "v0.1.0")
        self.assertEqual(plan(inputs(MODE="draft"))["build"], "8")

    def test_auto_selects_fixed_key_only_on_the_default_branch(self):
        configured = dict(HAS_ANDROID_STORE="true", HAS_ANDROID_STORE_PASSWORD="true",
                          HAS_ANDROID_ALIAS="true", HAS_ANDROID_KEY_PASSWORD="true")
        self.assertEqual(plan(inputs("android"))["sign_android"], "false")
        self.assertEqual(plan(inputs("android", **configured))["sign_android"], "true")
        self.assertEqual(plan(inputs("android", GITHUB_REF_NAME="topic", **configured))["sign_android"], "false")
        self.assertEqual(plan(inputs("linux", **configured))["sign_android"], "false")
        self.assertEqual(plan(inputs("android", SIGN_ANDROID="true", **configured))["sign_android"], "true")
        with self.assertRaises(ValueError):
            plan(inputs("android", SIGN_ANDROID="true"))
        with self.assertRaises(ValueError):
            plan(inputs("android", HAS_ANDROID_STORE="true"))

    def test_assets_and_integrity(self):
        for signed in (True, False):
            with tempfile.TemporaryDirectory() as tmp:
                source, output = Path(tmp) / "builds", Path(tmp) / "dist"
                matrix = plan(inputs())["matrix"]
                for target, name in assets(matrix, signed):
                    file = source / ("binary-" + target) / name
                    file.parent.mkdir(parents=True, exist_ok=True)
                    file.write_bytes(name.encode())
                collect(matrix, signed, "v1.0.0", source, output)
                lines = (output / "SHA256SUMS").read_text().splitlines()
                self.assertEqual(len(lines), 10)
                for line in lines:
                    digest, filename = line.split("  ")
                    self.assertIn("Momently-v1.0.0-", filename)
                    self.assertEqual(hashlib.sha256((output / filename).read_bytes()).hexdigest(), digest)
                self.assertFalse(list(output.glob("*-unsigned.apk")))

    def test_flat_single_target(self):
        for platform in ("linux", "ios", "android", "windows"):
            with tempfile.TemporaryDirectory() as tmp:
                source, output = Path(tmp), Path(tmp) / "dist"
                matrix = plan(inputs(platform))["matrix"]
                for _, name in assets(matrix, False):
                    (source / name).write_bytes(b"package")
                collect(matrix, False, "v1.0.0", source, output)
                self.assertEqual(len((output / "SHA256SUMS").read_text().splitlines()),
                                 5 if platform == "android" else 1)

    def test_select_native_macos_and_android_variants(self):
        for arch in ("x64", "arm64"):
            matrix = plan(inputs("macos", MACOS_ARCH=arch))["matrix"]
            self.assertEqual(matrix["include"][0]["runner"], "macos-15-intel" if arch == "x64" else "macos-15")
            self.assertEqual(list(assets(matrix, False)), [(f"macos-{arch}", f"Momently-macos-{arch}.dmg")])
        for signed in (True, False):
            suffix = "" if signed else "-test-signed"
            for mode in ("universal", "split"):
                matrix = plan(inputs("android", ANDROID_APKS=mode))["matrix"]
                files = [name for _, name in assets(matrix, signed)]
                self.assertEqual([f for f in files if f.endswith(".aab")], [f"Momently-android{suffix}.aab"])
                variants = [""] if mode == "universal" else ["-armeabi-v7a", "-arm64-v8a", "-x86_64", "-x86"]
                expected = [f"Momently-android{v}{suffix}.apk" for v in variants]
                self.assertCountEqual([f for f in files if f.endswith(".apk")], expected)
        for options in (dict(MACOS_ARCH="fat"), dict(ANDROID_APKS="../")):
            with self.assertRaises(ValueError):
                plan(inputs(**options))

    def test_reject_incomplete_or_unexpected_upload(self):
        for files in ({}, {"linux-x64.deb": b""}, {"linux-x64.deb": b"ok", "secret": b"not a binary"}):
            with tempfile.TemporaryDirectory() as tmp:
                source, output = Path(tmp) / "incoming", Path(tmp) / "dist"
                binary = source / "binary-linux-x64"
                binary.mkdir(parents=True)
                for name, data in files.items():
                    (binary / ("Momently-" + name)).write_bytes(data)
                with self.assertRaises(ValueError):
                    collect(plan(inputs("linux"))["matrix"], False, "v1.0.0", source, output)


if __name__ == "__main__":
    unittest.main()
