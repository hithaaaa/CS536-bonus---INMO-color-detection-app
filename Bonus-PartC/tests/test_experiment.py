# Bonus-PartC
import argparse
from pathlib import Path
import tempfile
import unittest

from scene_colors.experiment import Trial, describe


class ExperimentTests(unittest.TestCase):
    def test_describe_uses_expected_summary_statistics(self):
        stats = describe([10, 20, 30, 40, 50])
        self.assertEqual(stats["count"], 5)
        self.assertEqual(stats["mean"], 30.0)
        self.assertEqual(stats["median"], 30)
        self.assertEqual(stats["p95"], 48.0)

    def test_trial_writes_raw_log_and_summary(self):
        with tempfile.TemporaryDirectory() as directory:
            args = argparse.Namespace(url="ws://example.test/view", scenario="lab", run="01", network_notes="",
                                      stall_threshold=1)
            root = Path(directory)
            trial = Trial(args, root)
            trial.receive(1, b"jpeg", 10.0, 100.0)
            trial.receive(2, b"jpeg", 11.2, 101.2)
            trial.analyzed = trial.valid = 2
            trial.log(event="analyzed", sequence=2)
            trial.close(True)
            self.assertIn("analyzed", (root / "frames.csv").read_text())
            summary = (root / "summary.json").read_text()
            self.assertIn('"stall_count": 1', summary)
            self.assertIn('"completed_requested_duration": true', summary)
