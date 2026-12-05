"""
auth_face.py 단위 테스트
실행: python fracs/test_auth_face.py
"""
import sys
import unittest
from pathlib import Path
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parent))
import auth_face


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

    def test_valid_id_no_reference_returns_3(self):
        # 존재하지 않는 직원 → 레퍼런스 이미지 없음 → 불일치(3) 반환
        self.assertEqual(
            self._run_main(["auth_face.py", "/tmp/nonexistent.jpg", "nosuchemployee_xyz"]),
            3,
        )

    def test_valid_1char_employee_id_no_reference_returns_3(self):
        self.assertEqual(
            self._run_main(["auth_face.py", "/tmp/nonexistent.jpg", "X"]),
            3,
        )

    def test_valid_20char_employee_id_no_reference_returns_3(self):
        self.assertEqual(
            self._run_main(["auth_face.py", "/tmp/nonexistent.jpg", "a" * 20]),
            3,
        )


class TestMatchesFace(unittest.TestCase):
    """matches_face() 함수의 에지 케이스 테스트"""

    def test_missing_reference_returns_false(self):
        self.assertFalse(auth_face.matches_face("/tmp/any.jpg", "no_such_employee_xyz"))

    def test_nonexistent_input_image_no_reference_returns_false(self):
        self.assertFalse(auth_face.matches_face("/nonexistent_12345.jpg", "also_no_ref_xyz"))

    def test_input_unreadable_with_mocked_reference(self):
        import numpy as np

        dummy_ref = np.zeros((200, 200, 3), dtype=np.uint8)
        # 첫 번째 imread → 레퍼런스 이미지(유효), 두 번째 → 입력 이미지(None)
        side_effects = iter([dummy_ref, None])

        with patch("auth_face.Path.is_file", return_value=True), \
             patch("cv2.imread", side_effect=lambda *a, **kw: next(side_effects)):
            self.assertFalse(auth_face.matches_face("/nonexistent.jpg", "mock_emp"))


class TestLoadFaceVector(unittest.TestCase):
    """load_face_vector()가 올바른 형태를 반환하는지 테스트"""

    def test_output_shape(self):
        import numpy as np
        import cv2

        dummy_bgr = np.zeros((100, 100, 3), dtype=np.uint8)
        vec = auth_face.load_face_vector(dummy_bgr)
        self.assertEqual(vec.shape, (1, 200 * 200))

    def test_output_dtype_is_float(self):
        import numpy as np

        dummy_bgr = np.zeros((50, 50, 3), dtype=np.uint8)
        vec = auth_face.load_face_vector(dummy_bgr)
        self.assertTrue(vec.dtype in (float, "float64"))

    def test_equalization_changes_values(self):
        """히스토그램 평탄화가 실제로 적용되는지 확인"""
        import numpy as np

        dark_image = np.full((100, 100, 3), 10, dtype=np.uint8)
        bright_image = np.full((100, 100, 3), 245, dtype=np.uint8)
        vec_dark = auth_face.load_face_vector(dark_image)
        vec_bright = auth_face.load_face_vector(bright_image)
        # 평탄화 후 값이 달라야 함
        self.assertFalse(
            (vec_dark == vec_bright).all(),
            "서로 다른 밝기의 이미지가 동일한 벡터를 생성하면 안 됩니다.",
        )


class TestMatchesFaceEdgeCases(unittest.TestCase):
    """matches_face() 추가 엣지 케이스"""

    def test_multiple_faces_detected_returns_false(self):
        """두 개 이상의 얼굴이 감지되면 False 반환 (1개만 허용)"""
        import numpy as np
        import cv2

        dummy_ref = np.zeros((200, 200, 3), dtype=np.uint8)
        dummy_input = np.zeros((200, 200, 3), dtype=np.uint8)
        fake_faces = [(10, 10, 50, 50), (100, 100, 50, 50)]  # 2 faces

        with patch("auth_face.Path.is_file", return_value=True), \
             patch("cv2.imread", return_value=dummy_ref), \
             patch("cv2.CascadeClassifier") as mock_cc:
            mock_cascade = mock_cc.return_value
            mock_cascade.empty.return_value = False
            mock_cascade.detectMultiScale.return_value = fake_faces
            self.assertFalse(auth_face.matches_face("/img.jpg", "emp01"))

    def test_zero_faces_detected_returns_false(self):
        """얼굴이 감지되지 않으면 False 반환"""
        import numpy as np

        dummy = np.zeros((200, 200, 3), dtype=np.uint8)

        with patch("auth_face.Path.is_file", return_value=True), \
             patch("cv2.imread", return_value=dummy), \
             patch("cv2.CascadeClassifier") as mock_cc:
            mock_cascade = mock_cc.return_value
            mock_cascade.empty.return_value = False
            mock_cascade.detectMultiScale.return_value = []
            self.assertFalse(auth_face.matches_face("/img.jpg", "emp01"))

    def test_broken_cascade_raises_value_error(self):
        """Cascade 로드 실패 시 ValueError 발생"""
        import numpy as np

        dummy = np.zeros((200, 200, 3), dtype=np.uint8)

        with patch("auth_face.Path.is_file", return_value=True), \
             patch("cv2.imread", return_value=dummy), \
             patch("cv2.CascadeClassifier") as mock_cc:
            mock_cascade = mock_cc.return_value
            mock_cascade.empty.return_value = True  # broken cascade
            with self.assertRaises(ValueError):
                auth_face.matches_face("/img.jpg", "emp01")

    def test_exact_similarity_threshold_boundary(self):
        """유사도가 정확히 0.75이면 불일치로 처리 (> 0.75 필요)"""
        import numpy as np
        from unittest.mock import MagicMock

        dummy_ref = np.zeros((200, 200, 3), dtype=np.uint8)
        dummy_input = np.zeros((200, 200, 3), dtype=np.uint8)
        single_face = [(0, 0, 200, 200)]

        with patch("auth_face.Path.is_file", return_value=True), \
             patch("cv2.imread", return_value=dummy_ref), \
             patch("cv2.CascadeClassifier") as mock_cc, \
             patch("auth_face.cosine_similarity", return_value=np.array([[0.75]])):
            mock_cascade = mock_cc.return_value
            mock_cascade.empty.return_value = False
            mock_cascade.detectMultiScale.return_value = single_face
            self.assertFalse(auth_face.matches_face("/img.jpg", "emp01"))

    def test_above_threshold_returns_true(self):
        """유사도 0.76 이상이면 일치"""
        import numpy as np

        dummy = np.zeros((200, 200, 3), dtype=np.uint8)
        single_face = [(0, 0, 200, 200)]

        with patch("auth_face.Path.is_file", return_value=True), \
             patch("cv2.imread", return_value=dummy), \
             patch("cv2.CascadeClassifier") as mock_cc, \
             patch("auth_face.cosine_similarity", return_value=np.array([[0.90]])):
            mock_cascade = mock_cc.return_value
            mock_cascade.empty.return_value = False
            mock_cascade.detectMultiScale.return_value = single_face
            self.assertTrue(auth_face.matches_face("/img.jpg", "emp01"))


if __name__ == "__main__":
    unittest.main(verbosity=2)
