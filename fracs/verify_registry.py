"""Integration checks. Only for disposable fracs_registry_test on loopback."""
import os
from pathlib import Path
import tempfile
from unittest.mock import patch
import zipfile

import cv2
import numpy as np
import pymysql

import face_store as store
import registry


def expect(kind, action):
    try:
        action()
    except kind:
        return
    raise AssertionError("Expected rejection: " + str(kind))


def main():
    if os.environ.get("FACE_REGISTRY_DB") != "fracs_registry_test" or os.environ.get("FACE_REGISTRY_HOST") != "127.0.0.1":
        raise RuntimeError("Use a disposable registry test database")
    with tempfile.TemporaryDirectory() as tmp, zipfile.ZipFile("output/att_faces.zip") as archive:
        root = Path(tmp)
        for name in ("central","east","west"):
            f=root/name
            f.write_bytes(os.urandom(32))
            f.chmod(0o600)
        os.environ["FACE_REGISTRY_KEY_FILE"]=str(root/"central")

        if os.getenv("TEST_API_KEY"):
            import shutil
            shutil.copy(root/"central", os.environ["TEST_API_KEY"])

        def branch(name):
            os.environ["FACE_REGISTRY_USER"]=name
            os.environ["FACE_KEY_FILE"]=str(root/name)
            folder=root/(name+"_dataset")
            folder.mkdir(exist_ok=True)
            return folder

        def photo(person, number=1):
            raw=archive.read(f"s{person}/{number}.pgm")
            frame=cv2.imdecode(np.frombuffer(raw,np.uint8),cv2.IMREAD_COLOR)
            return cv2.imencode(".jpg",cv2.resize(frame,(200,200)))[1].tobytes()

        a=branch("east")
        with registry.session() as r:
            verified = r.employee("A")
            expect(PermissionError, lambda:r.employee("a"))
            expect(PermissionError, lambda:r.employee("missing"))
        expect(RuntimeError, lambda:store.store(a/"A.face",photo(20)))
        expect(PermissionError, lambda:store.store(a/"A.face",photo(20),confirmed=verified[:-1]+("WEST",)))
        assert not (a/"A.face").exists()
        store.store(a/"A.face",photo(20),confirmed=verified)
        print("PASS HR recheck, restricted import, audit transaction")
        with registry.session() as delayed:
            b=branch("west")
            expect(PermissionError,lambda:store.store(b/"B.face",photo(20,2)))
            expect(FileExistsError,lambda:store.store(b/"A.face",photo(1)))
            store.store(b/"B.face",photo(1))
            expect(ValueError,lambda:delayed.commit("C",photo(1),np.ones(128),[]))
        assert not (b/"C.face").exists()
        print("PASS real SFace cross-site duplicate, same ID and stale concurrent snapshot")
        with registry.session() as r:
            assert r.photo("A")==photo(20)
            assert r.rows["A"][0]=="EAST"
        expect(PermissionError,lambda:store.restore(b,"A"))
        (b/"B.face").unlink()
        assert store.restore_missing(b)==1
        assert store.restore_missing(b)==0 and not (b/"A.face").exists()
        assert store.decrypt(b/"B.face")==photo(1)
        store.sync(b)
        print("PASS site isolation, recovery and sync")
        def candidate(vector, gallery):
            return [store.duplicates.Candidate("A",.45)]
        # ORL subject 2 frame 7 is a genuine ambiguous comparison with subject 20.
        import subprocess
        with patch.object(subprocess, "run", return_value=subprocess.CompletedProcess([],0,b"APPROVE\n")) as ui:
            store.store(b/"C.face",photo(2,7),interactive=True)
            ui.assert_called_once()
            assert b" EAST\n" in ui.call_args.kwargs["input"][:64]
        with patch.object(store.duplicates,"compare",candidate), patch.object(store.duplicates,"review"):
            # The fixture injects a DB history failure for D only.
            expect(RuntimeError,lambda:store.store(b/"D.face",photo(4),interactive=True))
            assert not (b/"D.face").exists()
        with registry.session() as r:
            assert "D" not in r.rows
            r.cur.execute("SELECT emp_id,branch,candidate_id,candidate_branch,score,approved_by FROM face_review_history")
            row=r.cur.fetchone()
            assert row[:4]==("C","WEST","A","EAST") and .40<=row[4]<.50 and row[5].startswith("west@")
            expect(pymysql.MySQLError,lambda:r.cur.execute("DELETE FROM face_review_history"))
            r.cur.execute("CALL manage_employee_access('C','RESIGNED','test')")
        with registry.session() as r:
            assert "C" not in r.rows
            r.cur.execute("SELECT COUNT(*) FROM face_review_history")
            assert r.cur.fetchone()[0]==1
        print("PASS persistent approval, rollback, write protection, retirement and retention")
        from concurrent.futures import ThreadPoolExecutor
        from threading import Barrier
        ready = Barrier(2)
        vector = store.identity.reference(store.decode(photo(5)))
        def race(emp):
            with registry.session() as central:
                ready.wait(timeout=8)
                try:
                    central.commit(emp, photo(5), vector, [])
                    return True
                except ValueError:
                    return False
        with ThreadPoolExecutor(max_workers=2) as workers:
            assert sum(workers.map(race, ["D","E"]))==1
        print("PASS simultaneous writers only one succeeds")
        os.environ["FACE_REGISTRY_KEY_FILE"]=str(root/"west")
        with registry.session() as r:
            expect(ValueError,lambda:list(r.gallery()))
        del os.environ["FACE_REGISTRY_HOST"]
        expect(ValueError,lambda:store.store(b/"E.face",photo(5)))
        assert not (b/"E.face").exists()
        print("PASS wrong key and missing config fail closed")


if __name__=="__main__":
    main()
