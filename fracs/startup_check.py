"""Run under the same interpreter and account as auth_face.py."""
import sys


def verify():
    try:
        import cv2
        import numpy as np
        import auth_face
        import face_store
        import liveness
    except (ImportError, OSError):
        return 10
    try:
        face_store.cipher()
    except (ValueError, OSError):
        return 11
    try:
        auth_face.identity.self_test()
        with liveness.open_model() as model:
            image = liveness.mp.Image(image_format=liveness.mp.ImageFormat.SRGB,
                                      data=np.zeros((160, 160, 3), dtype=np.uint8))
            model.detect(image)
    except (RuntimeError, ValueError, OSError, AttributeError, cv2.error):
        return 12
    try:
        folder = face_store.DATASET
        if folder.is_symlink():
            return 13
        if not folder.exists():
            return 14
        found = False
        for path in folder.iterdir():
            if path.suffix == ".face":
                auth_face.reference_vector_for(path.stem)
                found = True
        return 0 if found else 14
    except (ValueError, OSError, cv2.error):
        return 13


if __name__ == "__main__":
    status = verify()
    if status in (0, 14):
        sys.stdout.buffer.write(b"READY\n")
    sys.exit(status)
