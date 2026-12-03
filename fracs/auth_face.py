import re
import sys
from pathlib import Path

import cv2
from sklearn.metrics.pairwise import cosine_similarity


ASSET_DIR = Path(__file__).resolve().parent


def load_face_vector(image):
    gray = cv2.cvtColor(image, cv2.COLOR_BGR2GRAY)
    equalized = cv2.equalizeHist(gray)
    return cv2.resize(equalized, (200, 200)).reshape(1, -1).astype(float)


def matches_face(input_path, employee_id):
    reference = ASSET_DIR / "dataset" / f"{employee_id}.jpg"
    if not reference.is_file():
        return False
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
    return cosine_similarity(reference_vector, input_vector)[0, 0] > 0.75


def main():
    if len(sys.argv) != 3 or not re.fullmatch(r"[A-Za-z0-9_-]{1,20}", sys.argv[2]):
        print("Usage: python auth_face.py <input_image_path> <employee_id>", file=sys.stderr)
        return 2

    try:
        matched = bool(matches_face(sys.argv[1], sys.argv[2]))
    except (ValueError, cv2.error) as error:
        print(f"Face verification error: {error}", file=sys.stderr)
        return 2

    print(matched)
    return 0 if matched else 3


if __name__ == "__main__":
    sys.exit(main())
