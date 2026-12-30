from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from zipfile import ZipFile

from check_package import android, desktop, DESKTOP, mobile_store_sign_in
from split_apk import payload, split
from release_plan import ANDROID_ABIS


class NativePayloads(unittest.TestCase):
    def setUp(self):
        tmp = TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)

    def package(self, name, files):
        path = self.root / name
        with ZipFile(path, "w") as archive:
            for file in files:
                content = b"data"
                if file.endswith("test.so"):
                    abi = file.split("/")[-2]
                    bits, cpu = {"arm64-v8a": (2, 183), "armeabi-v7a": (1, 40),
                                 "x86": (1, 3), "x86_64": (2, 62)}[abi]
                    content = b"\x7fELF" + bytes([bits, 1]) + bytes(12) + cpu.to_bytes(2, "little")
                archive.writestr(file, content)
        return path

    def test_mobile_store_isolation_in_apk_and_ios_bundle(self):
        apk = self.root / "test.apk"
        bundle = self.root / "Momently.app"
        with ZipFile(apk, "w") as package:
            for locale in ("values", "values-zh"):
                name = f"composeResources/app.momently.resources/{locale}/platform_library.commonMain.cvr"
                data = b"string|store_steam_sign_in|U3RlYW0="
                package.writestr("assets/" + name, data)
                (bundle / name).parent.mkdir(parents=True, exist_ok=True)
                (bundle / name).write_bytes(data)
        mobile_store_sign_in(apk)
        mobile_store_sign_in(bundle)
        with ZipFile(apk, "a") as package:
            package.writestr("classes2.dex", b"MOMENTLY_EPIC_CLIENT_ID")
        (bundle / "Momently.debug.dylib").write_bytes(b"EpicAuthorization")
        for package in (apk, bundle):
            with self.assertRaisesRegex(ValueError, "Epic login"):
                mobile_store_sign_in(package)

    def test_desktop_rejects_fat_and_mismatched_natives(self):
        for target, (sqlite, jna, skiko) in DESKTOP.items():
            natives = ["org/sqlite/native/" + sqlite, "com/sun/jna/" + jna]
            skia = self.root / skiko
            skia.write_bytes(b"skia")
            self.package("native.jar", natives)
            desktop(target, self.root)
            self.package("native.jar", natives + ["org/sqlite/native/Linux/x86/libsqlitejdbc.so"])
            with self.assertRaises(ValueError):
                desktop(target, self.root)
            self.package("native.jar", natives[:1])
            with self.assertRaises(ValueError):
                desktop(target, self.root)
            skia.unlink()

    def test_filtered_payload_keeps_non_native_files_and_selected_abi(self):
        common = ["AndroidManifest.xml", "classes.dex", "assets/image.png", "resources.arsc"]
        library = "lib/arm64-v8a/example.so"
        source = self.package("source.apk", common + [library, "lib/x86/example.so"])
        expected = payload(source, "arm64-v8a")
        self.assertEqual(expected, payload(self.package("valid.apk", common + [library])))
        self.assertNotEqual(expected, payload(self.package("missing.apk", common[1:] + [library])))
        self.assertNotEqual(expected, payload(source))
        with self.assertRaises(ValueError):
            split(source, source, "arm64-v8a", self.root)
        with self.assertRaises(ValueError):
            split(source, self.root / "other.apk", "*", self.root)

    def test_apk_and_bundle_require_expected_abis_and_resources(self):
        strings = [f"assets/composeResources/app.momently.resources/{locale}/test.cvr"
                   for locale in ("values", "values-zh")]
        libraries = [f"lib/{abi}/test.so" for abi in ANDROID_ABIS]
        fat = self.package("all.apk", strings + libraries)
        android("universal", fat)
        with ZipFile(self.root / "mislabeled.apk", "w") as wrong, ZipFile(fat) as source:
            for path in strings:
                wrong.writestr(path, source.read(path))
            wrong.writestr("lib/arm64-v8a/test.so", source.read("lib/x86/test.so"))
        with self.assertRaisesRegex(ValueError, "ELF architecture"):
            android("arm64-v8a", self.root / "mislabeled.apk")
        android("bundle", self.package("all.aab", ["base/" + f for f in strings + libraries]))
        for abi, native in zip(ANDROID_ABIS, libraries):
            android(abi, self.package("single.apk", strings + [native]))
            with self.assertRaises(ValueError):
                android(abi, fat)
            with self.assertRaises(ValueError):
                android(abi, self.package("missing.apk", strings[:1] + [native]))
            with self.assertRaises(ValueError):
                android("bundle", self.package("wrong.aab", ["base/" + f for f in strings + [native]]))


if __name__ == "__main__":
    unittest.main()
