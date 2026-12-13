import re
import sys
from pathlib import Path

import cv2
import numpy as np


ASSET_DIR = Path(__file__).resolve().parent


def load_face_vector(image):
    gray = cv2.cvtColor(image, cv2.COLOR_BGR2GRAY)
    resized = cv2.resize(gray, (200, 200))
    vector = cv2.equalizeHist(resized).reshape(-1).astype(float)
    return vector - vector.mean()


def cosine_similarity(reference, candidate):
    denominator = np.linalg.norm(reference) * np.linalg.norm(candidate)
    if denominator == 0:
        return 0.0
    return float(np.dot(reference, candidate) / denominator)


def matches_face(input_path, employee_id):
    if not re.fullmatch(r"[A-Za-z0-9_-]{1,20}", employee_id):
        raise ValueError("Invalid employee ID.")

    reference = ASSET_DIR / "dataset" / f"{employee_id}.jpg"
    try:
        reference.stat()
    except FileNotFoundError:
        raise ValueError("No face has been enrolled for this employee.") from None
    reference_image = cv2.imread(str(reference))
    if reference_image is None:
        raise ValueError("Unable to decode the enrolled reference image.")

    input_image = cv2.imread(input_path)
    if input_image is None:
        return False

    cascade = cv2.CascadeClassifier(str(ASSET_DIR / "haarcascade_frontalface_default.xml"))
    if cascade.empty():
        raise ValueError("Unable to load the face detector.")
    gray = cv2.cvtColor(input_image, cv2.COLOR_BGR2GRAY)
    faces = cascade.detectMultiScale(gray, 1.3, 5)
    if len(faces) != 1:
        return False

    x, y, width, height = faces[0]
    input_vector = load_face_vector(input_image[y:y + height, x:x + width])
    reference_vector = load_face_vector(reference_image)
    return cosine_similarity(reference_vector, input_vector) > 0.75


def main():
    if len(sys.argv) != 3 or not re.fullmatch(r"[A-Za-z0-9_-]{1,20}", sys.argv[2]):
        print("Usage: python auth_face.py <input_image_path> <employee_id>", file=sys.stderr)
        return 2

    try:
        matched = bool(matches_face(sys.argv[1], sys.argv[2]))
    except (OSError, ValueError, cv2.error) as error:
        print(f"Face verification error: {error}", file=sys.stderr)
        return 2

    print(matched)
    return 0 if matched else 3


if __name__ == "__main__":
    sys.exit(main())
