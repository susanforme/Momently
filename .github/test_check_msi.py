from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

from check_msi import check, verify_image


class WindowsInstaller(unittest.TestCase):
    def test_extracted_image_requires_all_files_and_matching_content(self):
        with TemporaryDirectory() as temp:
            source, extracted = Path(temp) / "source", Path(temp) / "extracted"
            for root in (source, extracted):
                (root / "app").mkdir(parents=True)
                (root / "Momently.exe").write_bytes(b"launcher")
                (root / "app" / "main.jar").write_bytes(b"original")
            (source / "app" / ".jpackage.xml").write_text("packaging metadata")
            marker = extracted / "app" / ".package"
            marker.write_bytes(b"wrong")
            with self.assertRaisesRegex(ValueError, r"\.package"):
                verify_image(source, extracted)
            marker.write_bytes(b"Momently")
            verify_image(source, extracted)
            (extracted / "app" / "main.jar").write_bytes(b"modified")
            with self.assertRaisesRegex(ValueError, "main.jar"):
                verify_image(source, extracted)
            (extracted / "app" / "main.jar").rename(extracted / "other.jar")
            with self.assertRaisesRegex(ValueError, "main.jar"):
                verify_image(source, extracted)

    def test_reject_empty_and_larger_installers_before_extraction(self):
        with TemporaryDirectory() as temp:
            base, candidate = Path(temp) / "base.msi", Path(temp) / "compact.msi"
            base.write_bytes(b"ref")
            for content in (b"", b"ref", b"larger"):
                candidate.write_bytes(content)
                with self.assertRaises(ValueError):
                    check(candidate, Path(temp), base)
