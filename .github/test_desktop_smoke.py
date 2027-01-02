from pathlib import Path
import runpy
import subprocess
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import Mock, patch


launch = runpy.run_path(str(Path(__file__).with_name("desktop-smoke.py")))["launch"]


class WindowsSmoke(unittest.TestCase):
    def run_probe(self, clock, results):
        with TemporaryDirectory() as tmp:
            home = Path(tmp)
            db = home / "local/Momently/momently.db"
            db.parent.mkdir(parents=True)
            db.touch()
            process = Mock(pid=42)
            process.poll.return_value = None
            runner = Mock(wraps=subprocess, TimeoutExpired=subprocess.TimeoutExpired)
            runner.Popen.return_value = process
            runner.run.side_effect = results
            timer = Mock()
            timer.monotonic.side_effect = clock
            with patch.dict(launch.__globals__, sys=Mock(platform="win32"), subprocess=runner,
                            time=timer, check_library=Mock(return_value=True)):
                try:
                    launch(home)
                finally:
                    process.terminate.assert_called_once()
            return runner.run

    def test_slow_first_probe_still_requires_two_successful_probes(self):
        run = self.run_probe([0, 1, 1, 17, 17, 19], [
            subprocess.TimeoutExpired("powershell", 15), Mock(returncode=0), Mock(returncode=0),
        ])
        self.assertEqual(run.call_count, 3)

    def test_timed_out_confirmation_does_not_pass_or_extend_the_deadline(self):
        with self.assertRaises(TimeoutError):
            self.run_probe([0, 86, 86, 88, 91], [
                Mock(returncode=0), subprocess.TimeoutExpired("powershell", 2),
            ])
