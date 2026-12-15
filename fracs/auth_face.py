import sys

import cv2
import numpy as np


if __package__:
    from .face_common import ASSET_DIR, FACE_SIZE, detect_faces, is_valid_employee_id, load_face_detector
else:
    from face_common import ASSET_DIR, FACE_SIZE, detect_faces, is_valid_employee_id, load_face_detector


MATCH_THRESHOLD = 0.75


def load_face_vector(image):
    gray = cv2.cvtColor(image, cv2.COLOR_BGR2GRAY)
    resized = cv2.resize(gray, FACE_SIZE)
    vector = cv2.equalizeHist(resized).reshape(-1).astype(float)
    return vector - vector.mean()


def cosine_similarity(reference, candidate):
    denominator = np.linalg.norm(reference) * np.linalg.norm(candidate)
    if denominator == 0:
        return 0.0
    return float(np.dot(reference, candidate) / denominator)


def read_capture(stream):
    limit = 5 * 1024 * 1024
    data = stream.read(limit + 1)
    if len(data) > limit or not data.startswith(b"\xff\xd8\xff"):
        return None
    try:
        return cv2.imdecode(np.frombuffer(data, dtype=np.uint8), cv2.IMREAD_COLOR)
    except cv2.error:
        return None


def reference_vector_for(employee_id):
    if not is_valid_employee_id(employee_id):
        raise ValueError("Invalid employee ID.")

    reference = ASSET_DIR / "dataset" / f"{employee_id}.jpg"
    if reference.is_symlink() or not reference.is_file():
        raise ValueError("Invalid or missing enrollment file.")
    reference_image = cv2.imread(str(reference))
    if reference_image is None:
        raise ValueError("Unable to decode the enrolled reference image.")

    return load_face_vector(reference_image)


def matches_face(input_path, employee_id):
    reference_vector = reference_vector_for(employee_id)
    input_image = read_capture(sys.stdin.buffer) if input_path == "-" else cv2.imread(input_path)
    if input_image is None:
        return False

    vector = candidate_vector(load_face_detector(), input_image)
    return vector is not None and cosine_similarity(reference_vector, vector) > MATCH_THRESHOLD


def candidate_vector(detector, frame, landmarks=None):
    faces = detect_faces(detector, frame)
    if len(faces) != 1:
        return None
    x, y, w, h = faces[0]
    if landmarks is not None:
        nose = landmarks[1]
        if not (x < nose.x * frame.shape[1] < x+w and y < nose.y * frame.shape[0] < y+h):
            return None
    return load_face_vector(frame[y:y+h, x:x+w])


def live_match(employee_id, poses):
    if __package__:
        from . import liveness
    else:
        import liveness
    reference = reference_vector_for(employee_id)
    detector = load_face_detector()

    def same_face(frame, landmarks):
        vector = candidate_vector(detector, frame, landmarks)
        return vector is not None and cosine_similarity(reference, vector) > MATCH_THRESHOLD

    return liveness.verify(sys.stdin.buffer, poses, read_capture, same_face)


def main():
    live = len(sys.argv) == 4 and sys.argv[1] == "--live"
    if (not live and len(sys.argv) != 3) or not is_valid_employee_id(sys.argv[2]):
        print("Usage: python auth_face.py <input_image_path> <employee_id>", file=sys.stderr)
        return 2

    try:
        matched = live_match(sys.argv[2], sys.argv[3]) if live else matches_face(sys.argv[1], sys.argv[2])
    except (OSError, ValueError, cv2.error) as error:
        print(f"Face verification error: {error}", file=sys.stderr)
        return 2

    sys.stdout.buffer.write(b"True\n" if matched else b"False\n")
    return 0 if matched else 3


if __name__ == "__main__":
    sys.exit(main())
