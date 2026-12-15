import os
from pathlib import Path
import sys
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch

import numpy as np

if __package__:
    from . import enrollment_access as access, face_store, save_face
else:
    import enrollment_access as access
    import face_store
    import save_face


class EnrollmentAccessTest(unittest.TestCase):
    @unittest.skipUnless(os.name == "posix", "POSIX credentials")
    def test_group_requires_process_and_directory_membership(self):
        with patch("grp.getgrnam") as group, patch("os.getgroups", return_value=[7654321]), \
             patch("os.getgrouplist", return_value=[7654321]) as directory:
            group.return_value.gr_gid = 7654321
            access.require_admin()
            group.assert_called_with("fracs-enrollers")
            directory.return_value = []
            with self.assertRaises(PermissionError):
                access.require_admin()
            group.side_effect = KeyError
            with self.assertRaises(PermissionError):
                access.require_admin()

    def test_denied_before_camera_or_key(self):
        with patch.object(access, "_posix_member", return_value=False), \
             patch.object(access, "_windows_member", return_value=False), \
             patch.object(sys, "argv", ["save_face.py", "emp01"]), \
             patch("cv2.VideoCapture") as camera, patch.object(face_store, "cipher") as key:
            self.assertEqual(save_face.main(), 1)
            with self.assertRaises(PermissionError):
                save_face.enroll(Path("emp01.face"))
            camera.assert_not_called()
            key.assert_not_called()

    def test_denied_direct_writes_and_migration(self):
        with TemporaryDirectory() as folder, patch.object(access, "require_admin", side_effect=PermissionError):
            root = Path(folder)
            original = root / "emp01.jpg"
            original.write_bytes(b"test")
            with self.assertRaises(PermissionError):
                face_store.store(root / "emp01.face", b"test")
            with self.assertRaises(PermissionError):
                face_store.migrate(root, remove=True)
            with self.assertRaises(PermissionError):
                face_store.init_key()
            self.assertEqual(list(root.iterdir()), [original])

    def test_revocation_before_publish_cleans_temporary_file(self):
        with TemporaryDirectory() as folder, patch.object(access, "require_admin",
                side_effect=[None, PermissionError]), patch.object(face_store, "cipher") as cipher:
            cipher.return_value.encrypt.return_value = b"encrypted"
            with self.assertRaises(PermissionError):
                face_store.store(Path(folder) / "emp01.face", b"\xff\xd8\xff")
            self.assertEqual(list(Path(folder).iterdir()), [])

    def test_admin_confirms_frame(self):
        frame = np.zeros((120, 160, 3), np.uint8)
        with patch.object(access, "require_admin"), patch.object(save_face, "load_face_detector"), \
             patch.object(save_face, "detect_faces", return_value=[(5, 5, 60, 60)]), \
             patch("cv2.VideoCapture") as camera, patch("cv2.imshow"), patch("cv2.destroyAllWindows"), \
             patch("cv2.waitKey", side_effect=[-1, ord("q"), 13]), \
             patch.object(save_face, "save_reference") as save:
            camera.return_value.read.return_value = (True, frame)
            self.assertFalse(save_face.enroll(Path("emp01.face")))
            save.assert_not_called()
            self.assertTrue(save_face.enroll(Path("emp01.face")))
            save.assert_called_once()
            self.assertFalse(save.call_args.args[1].any())
