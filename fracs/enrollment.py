"""Camera-only live enrollment. Only the reviewed neutral JPEG leaves this module."""
import os
from pathlib import Path
import secrets
import struct
import subprocess
import time

import cv2
import numpy as np

if __package__:
    from . import identity, liveness
else:
    import identity, liveness


HINT = dict(N="Relax face, eyes open", S="Smile", E="Close both eyes", M="Open mouth")


def quality(frame, points):
    h, w = frame.shape[:2]
    xy = np.array([(p.x*w, p.y*h) for p in points])
    if len(xy) < 264 or not np.isfinite(xy).all():
        return "Face not clear"
    x, y = xy.min(axis=0).astype(int)
    right, bottom = xy.max(axis=0).astype(int)
    if x < 4 or y < 4 or right >= w-4 or bottom >= h-4:
        return "Step back / center face"
    if min(right-x, bottom-y) < 120:
        return "Move closer"
    left_eye, right_eye = xy[33], xy[263]
    span = abs(right_eye[0]-left_eye[0])
    mid = (left_eye + right_eye)/2
    nose = xy[1]
    if (span < 50 or abs(right_eye[1]-left_eye[1]) > .18*span
            or abs(nose[0]-mid[0]) > .23*span or not .12*span < nose[1]-mid[1] < .8*span):
        return "Look straight ahead"
    gray = cv2.cvtColor(frame[y:bottom, x:right], cv2.COLOR_BGR2GRAY)
    if not 55 <= gray.mean() <= 205 or np.mean((gray < 10) | (gray > 245)) > .18:
        return "Adjust lighting"
    if cv2.Laplacian(cv2.resize(gray, (160, 160)), cv2.CV_64F).var() < 35:
        return "Hold still / check focus"
    return None


def portrait(frame, points):
    h, w = frame.shape[:2]
    xy = np.array([(p.x*w, p.y*h) for p in points])
    low = np.maximum(0, xy.min(axis=0).astype(int)-12)
    high = np.minimum([w, h], xy.max(axis=0).astype(int)+12)
    crop = frame[low[1]:high[1], low[0]:high[0]]
    ok, encoded = cv2.imencode(".jpg", crop)
    if not ok:
        raise ValueError("등록 사진 처리 실패")
    return encoded.tobytes(), identity.reference(cv2.imdecode(encoded, cv2.IMREAD_COLOR))


class Capture:
    def __init__(self):
        self.poses = "N" + "".join(secrets.choice("ESM")+"N" for _ in range(4))
        self.signatures = []
        self.jpeg = None
        self.reference = None

    def accept(self, model, frame):
        pose = self.poses[len(self.signatures)]
        points = liveness.check_pose(model, frame, pose)
        if points is None:
            return "One face only / " + HINT[pose]
        hint = quality(frame, points)
        if hint:
            return hint
        sig = liveness.scene_signature(frame)
        if sig is None or any(np.dot(sig, old) > .9999 for old in self.signatures):
            raise ValueError("반복 영상 감지. 처음부터 다시 촬영하세요.")
        vector = identity.feature(frame, points)
        if vector is None:
            return "Keep one face in view"
        if self.reference is None:
            self.jpeg, self.reference = portrait(frame, points)
        if not float(np.dot(vector, self.reference)) > identity.THRESHOLD:
            raise ValueError("같은 사람인지 확인할 수 없습니다. 다시 촬영하세요.")
        self.signatures.append(sig)
        return None


def capture(camera, model, employee, poses=None):
    state = Capture()
    frames = []
    if poses is not None:
        state.poses = poses
    deadline = time.monotonic() + 45
    ready_at = time.monotonic() + 1
    hint = ""
    window = "FRACS enrollment"
    while time.monotonic() < deadline:
        ok, frame = camera.read()
        if not ok or frame is None or not frame.size:
            raise OSError("카메라 연결을 확인하세요.")
        scale = min(1., 720/max(frame.shape[:2]))
        if scale < 1:
            frame = cv2.resize(frame, None, fx=scale, fy=scale)
        step = len(state.signatures)
        preview = frame.copy()
        lines = [f"{employee}   {step+1}/9   {HINT[state.poses[step]]}", hint or "Auto capture  |  Q: cancel"]
        for i, line in enumerate(lines):
            cv2.putText(preview, line, (10, 24+i*25), cv2.FONT_HERSHEY_SIMPLEX, .58,
                        (30, 255, 255), 2)
        cv2.imshow(window, preview)
        if cv2.waitKey(30) & 255 in (27, ord("q"), ord("Q")) or cv2.getWindowProperty(window, cv2.WND_PROP_VISIBLE) < 1:
            return None
        if time.monotonic() < ready_at:
            continue
        hint = state.accept(model, frame)
        if not hint:
            frames.append(frame.copy())
            if len(state.signatures) == 9:
                if time.monotonic() < deadline:
                    return frames
                break
            ready_at = time.monotonic() + .65
    raise ValueError("촬영 시간이 만료되었습니다. 처음부터 다시 시도하세요.")


def confirm(employee, jpeg):
    data = bytearray()
    for field in employee:
        raw = field.encode("utf-8")
        data.extend(struct.pack(">I", len(raw)) + raw)
    env = {k: v for k, v in os.environ.items() if not k.startswith(("EMPLOYEE_DB_", "FACE_", "REG_API_", "MYSQL_"))}
    try:
        p = subprocess.run(["java", "-Dfile.encoding=UTF-8", str(Path(__file__).with_name("EnrollmentReview.java"))],
                           input=bytes(data)+jpeg, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL,
                           env=env, timeout=120)
    except subprocess.TimeoutExpired:
        return False
    return p.returncode == 0 and p.stdout.strip() == b"APPROVE"
