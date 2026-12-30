from pathlib import Path
import runpy
import unittest
from unittest.mock import Mock, patch


smoke = runpy.run_path(str(Path(__file__).with_name("android-smoke.py")))


class AndroidSmoke(unittest.TestCase):
    def test_movie_results_require_the_default_providers_in_order(self):
        for title in smoke["labels"]("data_add", "add_remote"):
            for field, separator in (("text", "  ·  "), ("content-desc", " · ")):
                with self.subTest(title=title, field=field):
                    # The emulator exposes one heading, not a separate node per source.
                    xml = f"""<hierarchy>
                        <node package="app.momently" bounds="[0,0][1,1]" text="{title}"/>
                        <node package="app.momently" bounds="[0,0][1,1]" text="{title} · Wikidata · TMDB"/>
                        <node package="app.momently" bounds="[16,165][304,185]"
                              {field}="{title}{separator}TMDB · Wikidata"/>
                    </hierarchy>""".encode()
                    wait = smoke["wait_for_movie_results"]
                    with patch.dict(wait.__globals__, adb=Mock(side_effect=[b"1234", b"dumped", xml])):
                        self.assertEqual(smoke["bounds"](wait()), (16, 165, 304, 185))

    def test_accessible_titles_keep_their_distinguishing_text(self):
        normalize = smoke["accessible_label"]
        self.assertEqual(normalize("Backup and restore\nJSON · CSV"), "Backup and restore")
        self.assertEqual(normalize("在线结果  ·  TMDB · Wikidata"), "在线结果 · TMDB · Wikidata")
        self.assertNotEqual(normalize("Add"), normalize("Add server"))
        self.assertNotEqual(normalize("Add"), normalize("+ Add"))
