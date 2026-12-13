import re
from pathlib import Path

import cv2

ASSET_DIR = Path(__file__).resolve().parent
FACE_SIZE = (200, 200)
EMPLOYEE_ID = re.compile(r"[A-Za-z0-9_-]{1,20}")


def is_valid_employee_id(employee_id):
    return EMPLOYEE_ID.fullmatch(employee_id) is not None


def load_face_detector():
    detector = cv2.CascadeClassifier(str(ASSET_DIR / "haarcascade_frontalface_default.xml"))
    if detector.empty():
        raise ValueError("Unable to load the face detector.")
    return detector


def detect_faces(detector, frame):
    gray = cv2.cvtColor(frame, cv2.COLOR_BGR2GRAY)
    return detector.detectMultiScale(gray, 1.3, 5)
