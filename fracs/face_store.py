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
    from . import enrollment_access
    from .face_common import ASSET_DIR, is_valid_employee_id
else:
    import enrollment_access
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


def store(path, jpeg):
    enrollment_access.require_admin()
    aad = context(path)
    if not jpeg.startswith(b"\xff\xd8\xff") or len(jpeg) > LIMIT:
        raise ValueError("Invalid enrollment image.")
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
        os.link(staged, path)
    finally:
        if staged is not None:
            staged.unlink(missing_ok=True)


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
    count = 0
    for original in directory.glob("*.jpg"):
        target = original.with_suffix(".face")
        jpeg = read_regular(original, LIMIT)
        decode(jpeg)
        if not target.exists():
            store(target, jpeg)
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
    parser.add_argument("command", choices=["init-key", "migrate", "check-key"])
    parser.add_argument("--remove-originals", action="store_true")
    args = parser.parse_args()
    try:
        if args.command == "init-key":
            init_key()
        elif args.command == "migrate":
            print("Verified files:", migrate(DATASET, args.remove_originals))
        cipher()
        print("Key ready.")
    except (OSError, ValueError, cv2.error) as exc:
        print(str(exc) if type(exc) in (ValueError, PermissionError) else "Storage operation failed: " + type(exc).__name__,
              file=sys.stderr)
        sys.exit(1)
