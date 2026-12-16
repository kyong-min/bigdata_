import os
import subprocess
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch
import cv2
import numpy as np

if __package__:
    from . import duplicates as dup, face_store as store
else:
    import duplicates as dup
    import face_store as store


def vector(score):
    return np.array([score, np.sqrt(1-score*score)])


class DuplicateTest(unittest.TestCase):
    def setUp(self):
        tmp = self.enterContext(tempfile.TemporaryDirectory())
        self.folder = Path(tmp) / "dataset"
        self.folder.mkdir()
        self.key = Path(tmp) / "test.key"
        self.enterContext(patch.dict(os.environ, FACE_KEY_FILE=str(self.key)))
        if __package__:
            from .registry_fixture import Fixture
        else:
            from registry_fixture import Fixture
        self.enterContext(patch.object(store.registry, "session", Fixture().session))
        self.enterContext(patch.object(store, "DATASET", self.folder))
        self.enterContext(patch.object(store.enrollment_access, "require_admin"))
        store.init_key()
        self.photo = cv2.imencode(".jpg", np.zeros((100,100,3), np.uint8))[1].tobytes()
        self.feature = self.enterContext(patch.object(store.identity, "reference", return_value=vector(1)))
        self.a = self.folder / "A.face"
        self.b = self.folder / "B.face"
        store.store(self.a, self.photo)

    def test_strong_match_cannot_be_overridden(self):
        with patch.object(dup, "review"):
            with self.assertRaises(PermissionError):
                store.store(self.b, self.photo, interactive=True)
        self.assertEqual(list(self.folder.iterdir()), [self.a])
        self.assertEqual(store.decrypt(self.a), self.photo)

    def test_similar_needs_review(self):
        self.feature.side_effect = [vector(1),vector(.45)]
        with self.assertRaises(PermissionError):
            store.store(self.b,self.photo)
        self.assertFalse(self.b.exists())

    def test_approval_and_disjoint(self):
        self.feature.side_effect = [vector(1),vector(.45),vector(1),vector(.1),vector(.2)]
        with patch.object(subprocess, "run",return_value=subprocess.CompletedProcess([],0,b"APPROVE\n")) as ui:
            store.store(self.b,self.photo,interactive=True)
            store.store(self.folder / "C.face",self.photo,interactive=True)
            ui.assert_called_once()
            self.assertNotIn("B.face", str(ui.call_args.args))
        self.assertEqual(store.decrypt(self.b),self.photo)

    def test_close_timeout_or_forged_response(self):
        for result in (b"", b"APPROVE\nextra", subprocess.TimeoutExpired("java",120)):
            self.feature.side_effect = [vector(1),vector(.45)]
            with patch.object(subprocess,"run") as run:
                if isinstance(result,bytes):
                    run.return_value=subprocess.CompletedProcess([],0,result)
                else:
                    run.side_effect=result
                with self.assertRaises(PermissionError):
                    store.store(self.b,self.photo,interactive=True)
            self.assertFalse(self.b.exists())

    def test_changed_during_review(self):
        self.feature.side_effect = [vector(1),vector(.45)]
        with patch.object(dup,"review",side_effect=lambda *_:self.a.unlink()):
            with self.assertRaises(ValueError):
                store.store(self.b,self.photo,interactive=True)
        self.assertFalse(self.b.exists())

    def test_revoked_at_final_write(self):
        self.feature.side_effect = [vector(1),vector(.1)]
        with patch.object(store.enrollment_access, "require_admin",
                          side_effect=[None, None, PermissionError]):
            with self.assertRaises(PermissionError):
                store.store(self.b, self.photo)
        self.assertEqual(list(self.folder.iterdir()), [self.a])

    def test_bad_enrollment_blocks(self):
        self.a.write_bytes(b"broken")
        with self.assertRaises(ValueError):
            store.store(self.b,self.photo)
        self.assertFalse(self.b.exists())

    def test_case_variant_and_exclusive_lock(self):
        with self.assertRaises(FileExistsError):
            store.store(self.folder/"a.face",self.photo)
        with dup.exclusive(self.folder):
            with self.assertRaises(BlockingIOError):
                store.store(self.b,self.photo)
        self.assertFalse(self.b.exists())

    def test_migration_does_not_bypass(self):
        jpg=self.folder/"B.jpg"
        jpg.write_bytes(self.photo)
        with self.assertRaises(PermissionError):
            store.migrate(self.folder,remove=True)
        self.assertTrue(jpg.exists())
        self.assertFalse(self.b.exists())

    def test_all_candidates_in_score_order(self):
        hits = dup.compare(vector(1),[("C",vector(.42)),("B",vector(.48)),("A",vector(.39))])
        self.assertEqual([c.employee for c in hits],["B","C"])
        with patch.object(subprocess,"run",side_effect=[
                subprocess.CompletedProcess([],0,b"APPROVE\n"), subprocess.CompletedProcess([],0,b"")]):
            with self.assertRaises(PermissionError):
                dup.review("D",self.photo,hits,lambda _:self.photo)
