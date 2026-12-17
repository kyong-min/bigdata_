"""Local enrollment review. Never persist a second copy of a face or embedding."""
from contextlib import contextmanager
from dataclasses import dataclass
import os
from pathlib import Path
import struct
import subprocess
import sys

import numpy as np

if __package__:
    from . import identity
else:
    import identity

REVIEW = .40


@dataclass(frozen=True)
class Candidate:
    employee: str
    score: float
    branch: str = ""


@contextmanager
def exclusive(folder):
    """Use an OS lock, automatically released even if the enrolling process dies."""
    if folder.is_symlink() or not folder.is_dir():
        raise ValueError("등록 폴더를 확인하세요.")
    if os.name == "nt":
        import msvcrt
        lock = folder / ".enrollment.lock"
        if lock.is_symlink():
            raise ValueError("안전하지 않은 잠금 경로입니다.")
        descriptor = os.open(lock, os.O_RDWR | os.O_CREAT, 0o600)
    else:
        import fcntl
        descriptor = os.open(folder, os.O_RDONLY | os.O_DIRECTORY | os.O_NOFOLLOW)
    try:
        try:
            if os.name == "nt":
                msvcrt.locking(descriptor, msvcrt.LK_NBLCK, 1)
            else:
                fcntl.flock(descriptor, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except OSError as exc:
            raise BlockingIOError("다른 등록 작업이 진행 중이거나 폴더 잠금에 실패했습니다.") from exc
        yield
    finally:
        os.close(descriptor)


def compare(vector, gallery):
    matches = []
    if not np.isfinite(vector).all() or np.linalg.norm(vector) == 0:
        raise ValueError("유효하지 않은 신규 얼굴입니다.")
    unit = vector / np.linalg.norm(vector)
    for employee, reference in gallery:
        norm = np.linalg.norm(reference)
        if not np.isfinite(norm) or norm == 0:
            raise ValueError("유효하지 않은 기존 얼굴입니다.")
        score = float(np.dot(unit, reference / norm))
        if not np.isfinite(score):
            raise ValueError("얼굴 특징을 비교할 수 없습니다.")
        if score >= REVIEW:
            matches.append(Candidate(employee, min(1., score)))
    return sorted(matches, key=lambda m: (-m.score, m.employee))


def review(employee, jpeg, matches, read_candidate):
    """No approval on unavailable UI, timeout, close, or a partial decision."""
    blocked = matches[0].score >= identity.THRESHOLD
    source = Path(__file__).with_name("DuplicateReview.java")
    for index, match in enumerate(matches, 1):
        existing = read_candidate(match.employee)
        payload = struct.pack(">I", len(jpeg)) + jpeg + existing
        try:
            result = subprocess.run(
                ["java", "-Dfile.encoding=UTF-8", str(source)], timeout=120,
                input=(f"{employee} {match.employee} {match.score:.4f} {index} {len(matches)} "
                       f"{int(blocked)} {match.branch}\n").encode("ascii") + payload,
                stdout=subprocess.PIPE, stderr=subprocess.DEVNULL,
                env={k: v for k, v in os.environ.items() if not k.startswith(("EMPLOYEE_DB_", "FACE_", "REG_API_", "MYSQL_"))})
        except (OSError, subprocess.TimeoutExpired) as exc:
            raise PermissionError("검토 창을 실행할 수 없거나 시간이 만료되었습니다. 저장하지 않았습니다.") from exc
        if blocked or result.returncode != 0 or result.stdout != b"APPROVE\n":
            raise PermissionError("중복 의심으로 등록을 보류했습니다. 기존 사번과 신분증을 확인하세요.")


def audit():
    if __package__:
        from . import face_store
    else:
        import face_store
    face_store.enrollment_access.require_admin()
    gallery = []
    with face_store.registry.session() as central:
        for employee, vector in central.gallery():
            for match in compare(vector, gallery):
                print(central.rows[employee][0], employee, central.rows[match.employee][0],
                      match.employee, f"{match.score:.4f}")
            gallery.append((employee, vector))
    print(f"등록 {len(gallery)}명 검사 완료. 검토 기준 {REVIEW:.2f} 이상.")


if __name__ == "__main__":
    try:
        audit()
    except (ValueError, OSError, RuntimeError) as error:
        sys.exit(f"검사 중단: {error}")
