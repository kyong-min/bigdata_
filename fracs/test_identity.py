import unittest
from unittest.mock import patch, Mock
import numpy as np
if __package__:
    from . import identity
else:
    import identity


class IdentityTest(unittest.TestCase):
    def test_real_models_and_blank(self):
        identity.self_test()
        with self.assertRaises(ValueError):
            identity.reference(np.zeros((200, 200, 3), np.uint8))

    def test_bad_model_digest(self):
        with patch("pathlib.Path.read_bytes", return_value=b"broken"):
            with self.assertRaises(ValueError):
                identity.verified(next(iter(identity.MODELS)))

    def test_invalid_embeddings(self):
        recognizer = Mock()
        for vec in (np.zeros(128), np.ones(127), np.full(128, np.nan)):
            recognizer.feature.return_value = vec
            with self.assertRaises(ValueError):
                identity.embedding(recognizer, None)

    def test_landmark_mismatch(self):
        with patch.object(identity, "models") as models:
            detector, recognizer = Mock(), Mock()
            detector.detect.return_value = (1, np.ones((1, 15))*80)
            models.return_value = detector, recognizer
            point = Mock(x=.9, y=.9)
            self.assertIsNone(identity.feature(np.zeros((320,320,3),np.uint8), [point,point]))
            recognizer.feature.assert_not_called()
