import hashlib
import io
import math
import re

import cv2
import numpy as np
import mediapipe as mp

if __package__:
    from .face_common import ASSET_DIR
else:
    from face_common import ASSET_DIR


def open_model():
    model = (ASSET_DIR / "face_landmarker.task").read_bytes()
    if hashlib.sha256(model).hexdigest() != "64184e229b263107bc2b804c6625db1341ff2bb731874b0bcc2fe6544e0bc9ff":
        raise ValueError("Unexpected face landmark model")
    vision = mp.tasks.vision
    options = vision.FaceLandmarkerOptions(
        base_options=mp.tasks.BaseOptions(model_asset_buffer=model),
        num_faces=2, output_face_blendshapes=True)
    return vision.FaceLandmarker.create_from_options(options)


def pose_matches(pose, scores):
    values = [scores.get(key, -1) for key in
              ("eyeBlinkLeft", "eyeBlinkRight", "jawOpen", "mouthSmileLeft", "mouthSmileRight")]
    if not all(math.isfinite(v) and 0 <= v <= 1 for v in values):
        return False
    left, right, jaw, smile_l, smile_r = values
    if pose == "E":
        return min(left, right) >= .6 and jaw < .2
    if max(left, right) > .3:
        return False
    if pose == "M":
        return jaw >= .4
    if pose == "S":
        return min(smile_l, smile_r) >= .5 and jaw < .2
    return pose == "N" and jaw < .2 and max(smile_l, smile_r) < .35


def scene_signature(frame):
    gray = cv2.cvtColor(frame, cv2.COLOR_BGR2GRAY)
    small = cv2.resize(gray, (48, 48), interpolation=cv2.INTER_AREA).astype(np.float32)
    centered = small.ravel() - small.mean()
    norm = np.linalg.norm(centered)
    return None if norm == 0 else centered / norm


def verify(stream, poses, decode, matches_identity):
    if not re.fullmatch(r"N(?:[EMS]N){4}", poses):
        return False
    remaining = 5 * 1024 * 1024
    shape = None
    seen = set()
    signatures = []
    with open_model() as model:
        for pose in poses:
            header = stream.read(4)
            size = int.from_bytes(header, "big")
            remaining -= size + 4
            if len(header) != 4 or not size or remaining < 0:
                return False
            data = stream.read(size)
            if len(data) != size:
                return False
            digest = hashlib.sha256(data).digest()
            if digest in seen:
                return False
            seen.add(digest)
            frame = decode(io.BytesIO(data))
            if frame is None or max(frame.shape[:2]) > 720:
                return False
            if shape is not None and frame.shape != shape:
                return False
            shape = frame.shape
            signature = scene_signature(frame)
            if signature is None or any(np.dot(signature, prev) > .9999 for prev in signatures):
                return False
            signatures.append(signature)
            landmarks = check_pose(model, frame, pose)
            if landmarks is None or not matches_identity(frame, landmarks):
                return False
    return stream.read(1) == b""


def check_pose(model, frame, pose):
    rgb = cv2.cvtColor(frame, cv2.COLOR_BGR2RGB)
    result = model.detect(mp.Image(image_format=mp.ImageFormat.SRGB, data=rgb))
    if len(result.face_landmarks) != 1 or len(result.face_blendshapes) != 1:
        return None
    scores = {c.category_name: c.score for c in result.face_blendshapes[0]}
    return result.face_landmarks[0] if pose_matches(pose, scores) else None
