import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

import cv2
import numpy as np

if __package__:
    from . import evaluate_faces as ev, legacy_pixels
else:
    import evaluate_faces as ev, legacy_pixels


class EvaluationTest(unittest.TestCase):
    def setUp(self):
        self.enterContext(patch.object(ev.auth.identity, "reference", side_effect=legacy_pixels.load_face_vector))
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        (self.root / "enrolled").mkdir()
        self.image = np.zeros((200, 200, 3), dtype=np.uint8)
        self.image[:, :100] = 255
        for key, img in (("a", self.image), ("b", 255-self.image)):
            (self.root / "probes" / key).mkdir(parents=True)
            cv2.imwrite(str(self.root / "enrolled" / (key+".jpg")), img)
            cv2.imwrite(str(self.root / "probes" / key / "test.jpg"), np.roll(img, 1, axis=1))

    @patch.object(ev.auth.identity, "feature", side_effect=legacy_pixels.load_face_vector)
    def test_known_counts(self, detect):
        cv2.imwrite(str(self.root / "probes/b/wrong.jpg"), np.roll(self.image, 2, axis=1))
        stats = ev.evaluate(self.root)
        self.assertEqual(stats["genuine_trials"], 3)
        self.assertEqual(stats["impostor_trials"], 3)
        self.assertEqual(stats["FRR"], 1/3)
        self.assertEqual(stats["FAR"], 1/3)

    def test_no_face_counts_as_rejection(self):
        stats = ev.evaluate(self.root)
        self.assertEqual(stats["failed_before_comparison"], 2)
        self.assertEqual(stats["FRR"], 1)
        self.assertEqual(stats["FAR"], 0)

    def test_duplicate_refused(self):
        (self.root / "probes/a/test.jpg").write_bytes((self.root / "enrolled/a.jpg").read_bytes())
        with self.assertRaisesRegex(ValueError, "Duplicate"):
            ev.evaluate(self.root)

    def test_one_bad_frame_rejects_sequence(self):
        v = np.array([1., 0.])
        self.assertEqual(ev.score_trial("a", {"a": v, "b": -v}, [v]*8 + [-v]), (1, 0))
