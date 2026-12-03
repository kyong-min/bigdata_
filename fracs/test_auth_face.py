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


if __name__ == "__main__":
    unittest.main(verbosity=2)
