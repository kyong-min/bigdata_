"""Encrypted enrollment storage. Only ciphertext is staged on disk."""
import argparse
import hmac
import os
from pathlib import Path
import stat
import sys
from tempfile import NamedTemporaryFile

import cv2
import numpy as np
from cryptography.exceptions import InvalidTag
from cryptography.hazmat.primitives.ciphers.aead import AESGCM

if __package__:
    from . import enrollment_access, duplicates, identity, registry
    from .face_common import ASSET_DIR, is_valid_employee_id
else:
    import enrollment_access, duplicates, identity, registry
    from face_common import ASSET_DIR, is_valid_employee_id

MAGIC = b"FRACS01"
LIMIT = 5 * 1024 * 1024
DATASET = ASSET_DIR / "dataset"


def key_path():
    path = Path(os.environ.get("FACE_KEY_FILE", Path.home() / ".fracs" / "enrollment.key"))
    if not path.is_absolute() or path.resolve().is_relative_to(ASSET_DIR.parent.resolve()):
        raise ValueError("Use an absolute key path outside the project.")
    return path


def init_key():
    enrollment_access.require_admin()
    path = key_path()
    if any(DATASET.glob("*.face")):
        raise ValueError("Encrypted enrollments exist. Restore the original key.")
    path.parent.mkdir(mode=0o700, parents=True, exist_ok=True)
    with open(path, "xb", opener=lambda p, flags: os.open(p, flags, 0o600)) as output:
        output.write(AESGCM.generate_key(bit_length=256))
        output.flush()
        os.fsync(output.fileno())


def read_regular(path, limit, private=False):
    if path.is_symlink() or path.parent.is_symlink() or not path.is_file():
        raise ValueError("Missing or invalid storage file.")
    flags = os.O_RDONLY | getattr(os, "O_NOFOLLOW", 0) | getattr(os, "O_BINARY", 0)
    with os.fdopen(os.open(path, flags), "rb") as source:
        info = os.fstat(source.fileno())
        if not stat.S_ISREG(info.st_mode) or (private and os.name == "posix" and info.st_mode & 0o077):
            raise ValueError("Unsafe storage file or key permissions.")
        data = source.read(limit + 1)
    if len(data) > limit:
        raise ValueError("Storage file too large.")
    return data


def cipher():
    key = read_regular(key_path(), 32, private=True)
    if len(key) != 32:
        raise ValueError("Invalid enrollment key.")
    return AESGCM(key)


def context(path):
    if path.suffix != ".face" or not is_valid_employee_id(path.stem) or path.parent.is_symlink():
        raise ValueError("Invalid enrollment path.")
    return MAGIC + path.stem.encode("ascii")


def gallery(directory):
    for path in sorted(directory.iterdir()):
        if path.suffix.lower() == ".face":
            yield path.stem, identity.reference(decode(decrypt(path)))


def store(path, jpeg, *, interactive=False, confirmed=None):
    enrollment_access.require_admin()
    with duplicates.exclusive(path.parent):
        if any(p.suffix.lower() == ".jpg" for p in path.parent.iterdir()):
            raise ValueError("등록 폴더에 JPG가 남아 있습니다. 이전 검증 후 원본 정리를 완료하세요.")
        _checked_store(path, jpeg, interactive, confirmed)


def _snapshot(directory):
    state = {}
    for p in directory.iterdir():
        if p.suffix.lower() in (".face", ".jpg"):
            info = p.lstat()
            state[p.name] = (info.st_ino, info.st_size, info.st_mtime_ns)
    return state


def _checked_store(path, jpeg, interactive, confirmed=None):
    enrollment_access.require_admin()
    context(path)
    if not jpeg.startswith(b"\xff\xd8\xff") or len(jpeg) > LIMIT:
        raise ValueError("Invalid enrollment image.")
    before = _snapshot(path.parent)
    if any(name.lower() == path.name.lower() for name in before):
        raise FileExistsError("이미 등록된 사번입니다.")
    vector = identity.reference(decode(jpeg))
    with registry.session() as central:
        # All local references must be imported before new enrollments.
        local = dict(gallery(path.parent))
        if any(emp not in central.rows for emp in local):
            raise ValueError("기존 자료를 먼저 중앙 등록하세요. face_store.py sync")
        matches = _review(central, path.stem, jpeg, vector, interactive, local)
        def commit():
            if confirmed is None:
                central.commit(path.stem, jpeg, vector, matches)
            else:
                central.commit(path.stem, jpeg, vector, matches, confirmed)
        _publish(path, jpeg, before, commit)


def _review(central, employee, jpeg, vector, interactive, local):
    if any(emp.lower() == employee.lower() for emp in central.rows):
        raise FileExistsError("이미 중앙 등록된 사번입니다.")
    entries = dict(central.gallery())
    for emp, ref in local.items():
        if emp in entries and not np.allclose(ref, entries[emp], atol=1e-4):
            raise ValueError("중앙과 지점 자료가 일치하지 않습니다.")
        entries[emp] = ref
    matches = duplicates.compare(vector, entries.items())
    if matches:
        if not interactive:
            raise PermissionError("동일인 의심 후보가 있어 저장하지 않았습니다.")

        def read_candidate(candidate):
            enrollment_access.require_admin()
            return central.photo(candidate)

        matches = [duplicates.Candidate(m.employee, m.score, central.rows[m.employee][0])
                   for m in matches]
        duplicates.review(employee, jpeg, matches, read_candidate)
        if matches[0].score >= identity.THRESHOLD:
            raise PermissionError("동일인 의심으로 저장할 수 없습니다.")
    return matches


def _publish(path, jpeg, before, commit):
    aad = context(path)
    nonce = os.urandom(12)
    sealed = MAGIC + nonce + cipher().encrypt(nonce, jpeg, aad)
    staged = None
    try:
        with NamedTemporaryFile(dir=path.parent, suffix=".tmp", delete=False) as temp:
            staged = Path(temp.name)
            temp.write(sealed)
            temp.flush()
            os.fsync(temp.fileno())
        enrollment_access.require_admin()
        if before != _snapshot(path.parent):
            raise ValueError("등록 자료가 변경되었습니다. 다시 검토하세요.")
        commit()
        # Never make a file usable before the central record and audit are durable.
        enrollment_access.require_admin()
        os.link(staged, path)
    finally:
        if staged is not None:
            staged.unlink(missing_ok=True)


def sync(directory):
    """Import existing files under the same review policy, without overwriting them."""
    enrollment_access.require_admin()
    with duplicates.exclusive(directory):
        for path in sorted(directory.glob("*.face")):
            with registry.session() as central:
                jpeg = decrypt(path)
                if path.stem in central.rows:
                    if central.rows[path.stem][0] != central.branch or central.photo(path.stem) != jpeg:
                        raise ValueError("중앙과 지점 원본이 다릅니다. 관리자 확인 필요")
                    continue
                vector = identity.reference(decode(jpeg))
                matches = _review(central, path.stem, jpeg, vector, True, {})
                if decrypt(path) != jpeg:
                    raise ValueError("등록 파일이 변경되었습니다.")
                central.commit(path.stem, jpeg, vector, matches)


def restore(directory, employee):
    enrollment_access.require_admin()
    if not is_valid_employee_id(employee):
        raise ValueError("복구할 사번을 지정하세요.")
    with duplicates.exclusive(directory), registry.session() as central:
        if employee not in central.rows or central.rows[employee][0] != central.branch:
            raise PermissionError("해당 지점의 중앙 등록 자료가 없습니다.")
        path = directory / (employee + ".face")
        if path.exists() or path.is_symlink():
            raise FileExistsError("기존 파일은 덮어쓸 수 없습니다.")
        jpeg = central.photo(employee)
        identity.reference(decode(jpeg))
        _publish(path, jpeg, _snapshot(directory), lambda: central.photo(employee))


def restore_missing(directory):
    enrollment_access.require_admin()
    count = 0
    with duplicates.exclusive(directory), registry.session() as central:
        for emp, row in central.rows.items():
            if row[0] != central.branch:
                continue
            if not is_valid_employee_id(emp):
                raise ValueError("Invalid registry ID.")
            path = directory / (emp + ".face")
            jpeg = central.photo(emp)
            if path.exists():
                if not hmac.compare_digest(decrypt(path), jpeg):
                    raise ValueError("중앙과 지점 원본이 다릅니다. 관리자 확인 필요")
                continue
            identity.reference(decode(jpeg))
            _publish(path, jpeg, _snapshot(directory), lambda: central.photo(emp))
            count += 1
    return count


def decrypt(path):
    aad = context(path)
    blob = read_regular(path, LIMIT + len(MAGIC) + 28)
    if not blob.startswith(MAGIC) or len(blob) <= len(MAGIC) + 28:
        raise ValueError("Invalid enrollment format.")
    payload = blob[len(MAGIC):]
    try:
        return cipher().decrypt(payload[:12], payload[12:], aad)
    except InvalidTag:
        raise ValueError("Enrollment integrity check failed.") from None


def decode(jpeg):
    image = cv2.imdecode(np.frombuffer(jpeg, np.uint8), cv2.IMREAD_COLOR)
    if image is None:
        raise ValueError("Invalid enrollment image.")
    return image


def migrate(directory, remove=False):
    enrollment_access.require_admin()
    if directory.is_symlink() or not directory.is_dir():
        raise ValueError("Invalid dataset.")
    with duplicates.exclusive(directory):
        return _migrate_locked(directory, remove)


def _migrate_locked(directory, remove):
    count = 0
    for original in directory.glob("*.jpg"):
        target = original.with_suffix(".face")
        jpeg = read_regular(original, LIMIT)
        decode(jpeg)
        if not target.exists():
            _checked_store(target, jpeg, interactive=False)
        if not hmac.compare_digest(decrypt(target), jpeg):
            raise ValueError("Existing enrollment differs. Original retained.")
        if remove:
            if not hmac.compare_digest(read_regular(original, LIMIT), jpeg):
                raise ValueError("Source changed. Original retained.")
            enrollment_access.require_admin()
            original.unlink()
        count += 1
    return count


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("command", choices=["init-key", "migrate", "check-key", "sync", "restore", "restore-missing"])
    parser.add_argument("--employee", default="")
    parser.add_argument("--remove-originals", action="store_true")
    args = parser.parse_args()
    try:
        if args.command == "init-key":
            init_key()
        elif args.command == "sync":
            sync(DATASET)
            print("중앙 등록 동기화 완료")
        elif args.command == "restore-missing":
            print("지점 파일 복구 건수", restore_missing(DATASET))
        elif args.command == "restore":
            restore(DATASET, args.employee)
            print("지점 파일 복구 완료")
        elif args.command == "migrate":
            print("Verified files:", migrate(DATASET, args.remove_originals))
        cipher()
        print("Key ready.")
    except (OSError, ValueError, RuntimeError, cv2.error) as exc:
        print(str(exc) if type(exc) in (ValueError, PermissionError, RuntimeError) else "Storage operation failed: " + type(exc).__name__,
              file=sys.stderr)
        sys.exit(1)
