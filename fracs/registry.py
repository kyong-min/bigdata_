"""Server-side registry and offline maintenance. Never ship DB credentials to stations."""
from contextlib import contextmanager
import json
import os
from pathlib import Path
import uuid

import numpy as np
from cryptography.exceptions import InvalidTag
from cryptography.hazmat.primitives.ciphers.aead import AESGCM

if __package__:
    from . import enrollment_access, identity
    from .face_common import ASSET_DIR, is_valid_employee_id
else:
    import enrollment_access, identity
    from face_common import ASSET_DIR, is_valid_employee_id


def connect(account=None):
    import pymysql
    host = os.environ["FACE_REGISTRY_HOST"]
    tls = {}
    if host not in ("localhost", "127.0.0.1", "::1"):
        tls = dict(ssl_ca=os.environ["FACE_REGISTRY_CA"], ssl_verify_cert=True,
                   ssl_verify_identity=True)
    from_file = account[1] if account else os.environ.get("FACE_REGISTRY_PASSWORD_FILE")
    password = (private_file(from_file, 4096).decode().rstrip("\r\n") if from_file
                else os.environ["FACE_REGISTRY_PASSWORD"])
    if not password or not host:
        raise ValueError("중앙 등록 DB 접속 정보가 없습니다.")
    return pymysql.connect(host=host, port=int(os.getenv("FACE_REGISTRY_PORT", "3306")),
                           database=os.getenv("FACE_REGISTRY_DB", "employee_access_db"),
                           user=account[0] if account else os.environ["FACE_REGISTRY_USER"], password=password,
                           connect_timeout=5, read_timeout=15, write_timeout=15,
                           autocommit=True, charset="utf8mb4", **tls)


def private_file(filename, limit):
    if __package__:
        from .face_store import read_regular
    else:
        from face_store import read_regular
    path = Path(filename)
    if not path.is_absolute() or path.resolve().is_relative_to(ASSET_DIR.parent.resolve()):
        raise ValueError("중앙 키와 비밀번호는 프로젝트 외부에 보관하세요.")
    return read_regular(path, limit, private=True)


@contextmanager
def session(account=None):
    enrollment_access.require_admin()
    try:
        import pymysql
    except ImportError as error:
        raise RuntimeError("등록용 PyMySQL 패키지를 설치하세요.") from error
    try:
        key = private_file(os.environ["FACE_REGISTRY_KEY_FILE"], 32)
        if len(key) != 32:
            raise ValueError("중앙 등록 키는 32바이트여야 합니다.")
        with connect(account) as db, db.cursor() as cur:
            yield Registry(db, cur, AESGCM(key))
    except KeyError as error:
        raise ValueError("중앙 등록 설정 누락: " + str(error)) from None
    except pymysql.MySQLError as error:
        raise RuntimeError("중앙 등록 DB 오류. 재등록 전 동기화 상태를 확인하세요. "
                           + str(error.args[0] if error.args and isinstance(error.args[0], int) else "")) from None


class Registry:
    def __init__(self, db, cur, cipher):
        self.db, self.cur, self.cipher = db, cur, cipher
        cur.execute("SELECT branch FROM face_registrar WHERE login_name=SUBSTRING_INDEX(USER(),'@',1) AND enabled=1")
        row = cur.fetchone()
        if not row or not is_valid_employee_id(row[0]):
            raise PermissionError("중앙 등록 관리자 계정이 아닙니다.")
        self.branch = row[0]
        cur.execute("SELECT emp_id,branch,enrollment_id,encrypted_vector FROM face_registry")
        self.rows = {emp: (site, uid, blob) for emp, site, uid, blob in cur.fetchall()}

    def _crypt(self, emp, site, uid, kind, data, encrypt=False):
        aad = json.dumps(["SFace-v1",emp,site,uid,kind], separators=(",",":")).encode()
        if encrypt:
            nonce = os.urandom(12)
            return nonce + self.cipher.encrypt(nonce, data, aad)
        try:
            return self.cipher.decrypt(data[:12],data[12:],aad)
        except InvalidTag:
            raise ValueError("중앙 등록 데이터 무결성 오류") from None

    def gallery(self):
        for emp, (site, uid, blob) in self.rows.items():
            if not is_valid_employee_id(emp) or not is_valid_employee_id(site):
                raise ValueError("중앙 등록 사번 오류")
            data = self._crypt(emp,site,uid,"vector",blob)
            yield emp, np.frombuffer(data,dtype="<f4")

    def photo(self, emp):
        site, uid, _ = self.rows[emp]
        self.cur.execute("SELECT encrypted_photo FROM face_registry WHERE enrollment_id=%s", (uid,))
        row = self.cur.fetchone()
        if not row:
            raise ValueError("중앙 자료가 변경되었습니다.")
        return self._crypt(emp,site,uid,"photo",row[0])

    def employee(self, emp, lock=False):
        self.cur.execute("""SELECT e.emp_id,e.name,COALESCE(e.department,''),USER()
            FROM employinfo e JOIN employee_access a ON a.emp_id=e.emp_id
            WHERE e.emp_id=%s AND a.employment_status='ACTIVE'""" +
            (" FOR SHARE" if lock else ""), (emp,))
        row = self.cur.fetchone()
        if not row or row[0] != emp or not row[1].strip():
            raise PermissionError("재직 중인 사원의 정확한 사번과 이름을 확인하세요.")
        return (*row, self.branch)

    def commit(self, emp, jpeg, vector, matches, confirmed=None):
        if any(m.score >= identity.THRESHOLD for m in matches):
            raise PermissionError("중복 위험으로 등록할 수 없습니다.")
        uid = str(uuid.uuid4())
        approvals = [dict(candidate=m.employee, score=m.score,
                          site=self.rows[m.employee][0]) for m in matches]
        vector = np.asarray(vector, dtype="<f4").tobytes()
        cur = self.cur
        # Serialize only publication, never hold a DB lock while a person reviews photos.
        cur.execute("SELECT GET_LOCK('fracs.enrollment.v1',5)")
        if cur.fetchone()[0] != 1:
            raise BlockingIOError("다른 지점이 등록 중입니다. 다시 시도하세요.")
        try:
            self.db.begin()
            cur.execute("SELECT enrollment_id FROM face_registry FOR SHARE")
            if {r[0] for r in cur.fetchall()} != {r[1] for r in self.rows.values()}:
                raise ValueError("다른 지점의 등록 자료가 변경됐습니다. 다시 검사하세요.")
            enrollment_access.require_admin()
            if confirmed is not None and self.employee(emp, lock=True) != confirmed:
                raise PermissionError("인사 정보 또는 등록 담당자가 변경되었습니다.")
            cur.execute("SET @fracs_verified_id=%s", (uid if confirmed is not None else None,))
            cur.execute("""INSERT INTO face_registry
                (emp_id,branch,enrollment_id,encrypted_vector,encrypted_photo,approvals)
                VALUES (%s,%s,%s,%s,%s,%s)""",
                (emp,self.branch,uid,self._crypt(emp,self.branch,uid,"vector",vector,True),
                 self._crypt(emp,self.branch,uid,"photo",jpeg,True),json.dumps(approvals)))
            cur.execute("SELECT COUNT(*) FROM face_review_history WHERE enrollment_id=%s",(uid,))
            if cur.fetchone()[0] != len(approvals):
                raise ValueError("승인 이력 저장 실패")
            cur.execute("SELECT COUNT(*) FROM face_enrollment_history WHERE enrollment_id=%s", (uid,))
            if cur.fetchone()[0] != 1:
                raise ValueError("등록 이력 저장 실패")
            self.db.commit()
        except Exception:
            self.db.rollback()
            raise
        finally:
            cur.execute("SELECT RELEASE_LOCK('fracs.enrollment.v1')")
