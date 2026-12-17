import os
from io import BytesIO
import sys
import unittest
from contextlib import ExitStack
from pathlib import Path
from tempfile import TemporaryDirectory
from unittest.mock import patch

import numpy as np

if __package__:
    from . import auth_face, face_test, save_face, legacy_pixels
else:
    import auth_face
    import legacy_pixels
    import face_test
    import save_face


def store_fixture(path, face):
    import cv2
    ok, data = cv2.imencode(".jpg", cv2.resize(face, (200, 200)))
    if not ok:
        raise OSError("fixture")
    auth_face.face_store.store(path, data.tobytes(), interactive=True)


class TestMainArgValidation(unittest.TestCase):
    """main()의 인자 검증 로직 테스트"""

    def _run_main(self, argv):
        with patch.object(sys, "argv", argv):
            return auth_face.main()

    def test_no_args_returns_2(self):
        self.assertEqual(self._run_main(["auth_face.py"]), 2)

    def test_one_arg_returns_2(self):
        self.assertEqual(self._run_main(["auth_face.py", "/tmp/img.jpg"]), 2)

    def test_four_args_returns_2(self):
        self.assertEqual(self._run_main(["auth_face.py", "a", "b", "c"]), 2)

    def test_employee_id_with_spaces_returns_2(self):
        self.assertEqual(self._run_main(["auth_face.py", "/tmp/img.jpg", "id with space"]), 2)

    def test_employee_id_too_long_returns_2(self):
        self.assertEqual(self._run_main(["auth_face.py", "/tmp/img.jpg", "a" * 21]), 2)

    def test_employee_id_with_semicolon_returns_2(self):
        self.assertEqual(self._run_main(["auth_face.py", "/tmp/img.jpg", "'; DROP TABLE"]), 2)

    def test_empty_employee_id_returns_2(self):
        self.assertEqual(self._run_main(["auth_face.py", "/tmp/img.jpg", ""]), 2)

    def test_missing_enrollment_returns_operational_error(self):
        with TemporaryDirectory() as directory, patch.object(auth_face, "ASSET_DIR", Path(directory)):
            for employee_id in ("X", "nosuchemployee_xyz", "a" * 20):
                with self.subTest(employee_id=employee_id):
                    self.assertEqual(self._run_main(["auth_face.py", "/tmp/image.jpg", employee_id]), 2)


class TestLoadFaceVector(unittest.TestCase):
    """load_face_vector()가 올바른 형태를 반환하는지 테스트"""

    def test_output_shape(self):
        dummy_bgr = np.zeros((100, 100, 3), dtype=np.uint8)
        vec = legacy_pixels.load_face_vector(dummy_bgr)
        self.assertEqual(vec.shape, (200 * 200,))

    def test_output_dtype_is_float(self):
        dummy_bgr = np.zeros((50, 50, 3), dtype=np.uint8)
        vec = legacy_pixels.load_face_vector(dummy_bgr)
        self.assertTrue(vec.dtype in (float, "float64"))

    def test_uniform_vectors_do_not_match(self):
        dark = legacy_pixels.load_face_vector(np.full((20, 20, 3), 10, dtype=np.uint8))
        bright = legacy_pixels.load_face_vector(np.full((20, 20, 3), 245, dtype=np.uint8))
        self.assertEqual(auth_face.cosine_similarity(dark, bright), 0.0)

    def test_centered_similarity_distinguishes_opposite_patterns(self):
        pattern = np.zeros((200, 200, 3), dtype=np.uint8)
        pattern[:, :100] = 220
        vector = legacy_pixels.load_face_vector(pattern)
        inverted = legacy_pixels.load_face_vector(255 - pattern)
        self.assertAlmostEqual(auth_face.cosine_similarity(vector, vector), 1.0)
        self.assertAlmostEqual(auth_face.cosine_similarity(vector, inverted), -1.0)


class EncryptedFixture(unittest.TestCase):
    def setUp(self):
        self.enterContext(patch.object(auth_face.face_store.enrollment_access, "require_admin"))
        temporary = TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.key = Path(temporary.name) / "test.key"
        self.enterContext(patch.dict(os.environ, FACE_KEY_FILE=str(self.key)))
        if __package__:
            from .registry_fixture import Fixture
        else:
            from registry_fixture import Fixture
        self.enterContext(patch.object(auth_face.face_store.registry, "session", Fixture().session))
        self.enterContext(patch.object(auth_face.face_store, "DATASET", Path(temporary.name)))
        auth_face.face_store.init_key()
        self.enterContext(patch.object(auth_face.identity, "reference", return_value=np.ones(128)))


class TestMatchesFace(EncryptedFixture):

    def setUp(self):
        super().setUp()
        fixtures = ExitStack()
        self.addCleanup(fixtures.close)
        assets = Path(fixtures.enter_context(TemporaryDirectory()))
        fixtures.enter_context(patch.object(auth_face, "ASSET_DIR", assets))
        dataset = assets / "dataset"
        dataset.mkdir()


        self.image = np.zeros((200, 200, 3), dtype=np.uint8)
        store_fixture(dataset / "emp01.face", self.image)
        self.imread = fixtures.enter_context(patch("cv2.imread", return_value=self.image))
        models = fixtures.enter_context(patch.object(auth_face.identity, "models"))
        from unittest.mock import MagicMock
        self.detector = MagicMock()
        recognizer = MagicMock()
        recognizer.alignCrop.return_value = np.zeros((112,112,3),np.uint8)
        recognizer.feature.return_value = np.ones((1,128))
        models.return_value = (self.detector, recognizer)
        self.detector.detect.return_value = (1, np.ones((1,15))*80)

    def test_capture_pipe(self):
        import cv2
        ok, jpeg = cv2.imencode(".jpg", self.image)
        self.assertTrue(ok)
        self.assertEqual(auth_face.read_capture(BytesIO(jpeg.tobytes())).shape, self.image.shape)
        for data in (b"", b"invalid", b"\xff\xd8\xff" + bytes(5 * 1024 * 1024)):
            self.assertIsNone(auth_face.read_capture(BytesIO(data)))

    def test_unreadable_input_returns_false(self):
        self.imread.return_value = None
        self.assertFalse(auth_face.matches_face("/img.jpg", "emp01"))

    def test_multiple_faces_detected_returns_false(self):
        self.detector.detect.return_value = (1, np.ones((2,15))*80)
        self.assertFalse(auth_face.matches_face("/img.jpg", "emp01"))

    def test_zero_faces_detected_returns_false(self):
        self.detector.detect.return_value = (1, None)
        self.assertFalse(auth_face.matches_face("/img.jpg", "emp01"))

    def test_broken_model_raises_value_error(self):
        self.detector.detect.side_effect = ValueError
        with self.assertRaises(ValueError):
            auth_face.matches_face("/img.jpg", "emp01")

    def test_exact_similarity_threshold_boundary(self):
        with patch.object(auth_face, "cosine_similarity", return_value=auth_face.MATCH_THRESHOLD):
            self.assertFalse(auth_face.matches_face("/img.jpg", "emp01"))

    def test_above_threshold_returns_true(self):
        with patch.object(auth_face, "cosine_similarity", return_value=0.90):
            self.assertTrue(auth_face.matches_face("/img.jpg", "emp01"))


class TestEnrollment(EncryptedFixture):

    def test_encrypted_roundtrip_and_tampering(self):
        store = auth_face.face_store
        path = self.key.parent / "emp01.face"
        store_fixture(path, np.zeros((40, 40, 3), np.uint8))
        blob = path.read_bytes()
        self.assertTrue(blob.startswith(store.MAGIC))
        self.assertEqual(store.decode(store.decrypt(path)).shape, (200, 200, 3))
        other = path.with_name("emp02.face")
        other.write_bytes(blob)
        with self.assertRaises(ValueError):
            store.decrypt(other)
        path.write_bytes(blob[:-1] + bytes([blob[-1] ^ 1]))
        with self.assertRaises(ValueError):
            store.decrypt(path)
        self.assertEqual(set(path.parent.iterdir()), {path, other, self.key})

    def test_migration_and_wrong_key(self):
        store = auth_face.face_store
        directory = self.key.parent / "dataset"
        directory.mkdir()
        jpg = directory / "emp01.jpg"
        save_face.cv2.imwrite(str(jpg), np.zeros((40, 40, 3), np.uint8))
        original = jpg.read_bytes()
        with patch.object(auth_face, "ASSET_DIR", directory.parent):
            with self.assertRaises(ValueError):
                auth_face.reference_vector_for("emp01")
        self.assertEqual(store.migrate(directory), 1)
        self.assertTrue(jpg.exists())
        key = self.key.read_bytes()
        self.key.write_bytes(os.urandom(32))
        with self.assertRaises(ValueError):
            store.migrate(directory, remove=True)
        self.assertEqual(jpg.read_bytes(), original)
        self.key.write_bytes(key)
        self.assertEqual(store.migrate(directory, remove=True), 1)
        self.assertFalse(jpg.exists())
        self.assertEqual(store.decrypt(jpg.with_suffix(".face")), original)

    def test_no_key_no_file(self):
        self.key.unlink()
        path = self.key.parent / "emp01.face"
        with self.assertRaises(ValueError):
            store_fixture(path, np.zeros((40, 40, 3), np.uint8))
        self.assertFalse(path.exists())

    def test_duplicate_enrollment_preserves_reference(self):
        with TemporaryDirectory() as directory:
            path = Path(directory) / "emp01.face"
            face = np.zeros((32, 32, 3), dtype=np.uint8)
            store_fixture(path, face)
            original = path.read_bytes()
            with self.assertRaises(FileExistsError):
                store_fixture(path, 255 - face)
            self.assertEqual(path.read_bytes(), original)
            self.assertEqual(list(path.parent.iterdir()), [path])

    def test_encoding_failure_preserves_existing_reference(self):
        with TemporaryDirectory() as directory:
            path = Path(directory) / "emp01.face"
            path.write_bytes(b"old reference")
            from types import SimpleNamespace
            with patch("cv2.imencode", return_value=(False, None)):
                with self.assertRaises(ValueError):
                    save_face.enrollment.portrait(np.zeros((40,40,3),np.uint8),
                                                 [SimpleNamespace(x=.5,y=.5)])
            self.assertEqual(path.read_bytes(), b"old reference")
            self.assertEqual(list(path.parent.iterdir()), [path])

    def test_multiple_faces_do_not_create_reference(self):
        frame = np.zeros((32, 32, 3), dtype=np.uint8)
        live = save_face.enrollment
        with (patch.object(save_face.api, "start", return_value={"employee":["emp01"],"poses":"NENENENEN"}),
              patch.object(live.liveness, "open_model") as model,
              patch("cv2.VideoCapture") as camera, patch("cv2.imshow"),
              patch("cv2.waitKey", side_effect=[13, ord("q")]),
              patch("cv2.getWindowProperty",return_value=1),
              patch.object(live.time,"monotonic",side_effect=[0,0,1,2,3]),
              patch("cv2.destroyAllWindows"), patch.object(save_face.api, "publish") as save):
            model.return_value.__enter__.return_value.detect.return_value.face_landmarks = [[], []]
            camera.return_value.read.return_value = (True, frame)
            self.assertFalse(save_face.enroll(Path("emp01.face")))
            save.assert_not_called()
            camera.return_value.release.assert_called_once()


class TestWebcamPreview(unittest.TestCase):

    def test_read_failure_releases_camera_and_returns_error(self):
        with patch.object(face_test, "load_face_detector"), \
             patch("cv2.VideoCapture") as capture, patch("cv2.destroyAllWindows") as close_windows:
            camera = capture.return_value
            camera.read.return_value = (False, None)
            self.assertEqual(face_test.main(), 1)
            camera.release.assert_called_once()
            close_windows.assert_called_once()


if __name__ == "__main__":
    unittest.main(verbosity=2)
