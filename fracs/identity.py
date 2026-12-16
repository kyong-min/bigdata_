"""Local YuNet detection and SFace identity verification."""
from functools import lru_cache
import hashlib
from pathlib import Path

import cv2
import numpy as np

MODELS = {
    "face_detection_yunet_2023mar.onnx": "8f2383e4dd3cfbb4553ea8718107fc0423210dc964f9f4280604804ed2552fa4",
    "face_recognition_sface_2021dec.onnx": "0ba9fbfa01b5270c96627c4ef784da859931e02f04419c829e83484087c34e79",
}
# Pilot value, not a calibrated operating point.
THRESHOLD = 0.50


def verified(name):
    path = Path(__file__).resolve().parent / name
    if path.is_symlink() or hashlib.sha256(path.read_bytes()).hexdigest() != MODELS[name]:
        raise ValueError("Unexpected identity model")
    return str(path)


@lru_cache(maxsize=1)
def models():
    # One matcher process handles one sequential frame stream.
    yunet, sface = map(verified, MODELS)
    return (cv2.FaceDetectorYN.create(yunet, "", (320, 320), 0.85, 0.3, 500),
            cv2.FaceRecognizerSF.create(sface, ""))


def feature(frame, landmarks=None):
    detector, recognizer = models()
    height, width = frame.shape[:2]
    scale = min(720 / max(width, height), max(1., 256 / min(width, height)))
    image = cv2.resize(frame, None, fx=scale, fy=scale) if scale != 1 else frame
    h, w = image.shape[:2]
    detector.setInputSize((w, h))
    _, faces = detector.detect(image)
    if faces is None or len(faces) != 1 or not np.isfinite(faces).all():
        return None
    face = faces[0]
    x, y, fw, fh = face[:4]
    if min(fw, fh) < 40:
        return None
    if landmarks is not None:
        nose = landmarks[1]
        if not (x < nose.x * w < x+fw and y < nose.y * h < y+fh):
            return None
    aligned = recognizer.alignCrop(image, face)
    # Fuse normalized views, keeping a single decision threshold.
    combined = embedding(recognizer, aligned) + embedding(recognizer, cv2.flip(aligned, 1))
    norm = np.linalg.norm(combined)
    if not np.isfinite(norm) or norm < 1e-6:
        raise ValueError("Inconsistent SFace embeddings")
    return combined / norm


def embedding(recognizer, aligned):
    vector = recognizer.feature(aligned).reshape(-1).copy()
    norm = np.linalg.norm(vector)
    if vector.size != 128 or not np.isfinite(norm) or norm <= 0:
        raise ValueError("Invalid SFace embedding")
    return vector / norm


def reference(image):
    result = feature(image)
    if result is None:
        raise ValueError("Enrollment cannot be aligned. Re-enrollment required.")
    return result


def self_test():
    _, recognizer = models()
    feature(np.zeros((320, 320, 3), np.uint8))
    embedding(recognizer, np.zeros((112, 112, 3), np.uint8))
