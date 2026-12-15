import io
import unittest
from types import SimpleNamespace
from unittest.mock import patch

import cv2
import numpy as np

if __package__:
    from . import auth_face, liveness
else:
    import auth_face
    import liveness


POSES = "NENMNSNEN"


def observation(pose):
    values = dict(eyeBlinkLeft=pose == "E", eyeBlinkRight=pose == "E",
                  jawOpen=pose == "M", mouthSmileLeft=pose == "S", mouthSmileRight=pose == "S")
    scores = [SimpleNamespace(category_name=k, score=float(v)) for k, v in values.items()]
    return SimpleNamespace(face_landmarks=[[pose]], face_blendshapes=[scores])


class TestLiveSequence(unittest.TestCase):
    def setUp(self):
        jpeg = cv2.imencode(".jpg", np.zeros((160, 160, 3), np.uint8))[1].tobytes()
        self.packet = (len(jpeg).to_bytes(4, "big") + jpeg) * 9

    def check_sequence(self, observed, identity=lambda frame, points: True):
        with patch.object(liveness, "open_model") as model:
            model.return_value.__enter__.return_value.detect.side_effect = [
                observation(p) for p in observed]
            return liveness.verify(io.BytesIO(self.packet), POSES, auth_face.read_capture, identity)

    def test_requested_order(self):
        self.assertTrue(self.check_sequence(POSES))

    def test_still_and_wrong_order(self):
        self.assertFalse(self.check_sequence("N" * 9))
        self.assertFalse(self.check_sequence("NMNENSNEN"))

    def test_identity_failure_on_action(self):
        self.assertFalse(self.check_sequence(POSES, lambda frame, points: points != ["S"]))

    def test_invalid_score(self):
        self.assertFalse(liveness.pose_matches("N", {}))

    def test_trailing_or_missing_bytes(self):
        self.packet += b"x"
        self.assertFalse(self.check_sequence(POSES))
        self.packet = self.packet[:-2]
        self.assertFalse(self.check_sequence(POSES))

    def test_model_failure_is_not_a_match(self):
        with patch.object(liveness, "open_model", side_effect=OSError):
            with self.assertRaises(OSError):
                liveness.verify(io.BytesIO(self.packet), POSES, auth_face.read_capture, None)

    def test_real_model_rejects_blank_frames(self):
        self.assertFalse(liveness.verify(io.BytesIO(self.packet), POSES,
                                         auth_face.read_capture, lambda *_: True))
