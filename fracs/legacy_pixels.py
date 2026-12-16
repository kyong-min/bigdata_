"""Previous matcher retained only for offline comparisons."""
import cv2
if __package__:
    from .face_common import FACE_SIZE, detect_faces
else:
    from face_common import FACE_SIZE, detect_faces


def load_face_vector(image):
    gray = cv2.cvtColor(image, cv2.COLOR_BGR2GRAY)
    resized = cv2.resize(gray, FACE_SIZE)
    vector = cv2.equalizeHist(resized).reshape(-1).astype(float)
    return vector - vector.mean()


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


