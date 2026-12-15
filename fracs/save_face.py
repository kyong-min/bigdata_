import os
import sys
from pathlib import Path
from tempfile import NamedTemporaryFile

import cv2

if __package__:
    from .face_common import ASSET_DIR, FACE_SIZE, detect_faces, is_valid_employee_id, load_face_detector
else:
    from face_common import ASSET_DIR, FACE_SIZE, detect_faces, is_valid_employee_id, load_face_detector


def save_reference(path, face):
    resized = cv2.resize(face, FACE_SIZE)
    encoded, jpeg = cv2.imencode(".jpg", resized)
    if not encoded:
        raise OSError("얼굴 이미지를 인코딩할 수 없습니다.")

    temp_path = None
    try:
        with NamedTemporaryFile(dir=path.parent, suffix=".jpg", delete=False) as temp:
            temp_path = Path(temp.name)
            temp.write(jpeg.tobytes())
            temp.flush()
            os.fsync(temp.fileno())
        # Publish only a complete file and never overwrite a concurrent enrollment.
        os.link(temp_path, path)
    finally:
        if temp_path is not None:
            temp_path.unlink(missing_ok=True)


def enroll(path):
    detector = load_face_detector()
    camera = cv2.VideoCapture(0)
    try:
        if not camera.isOpened():
            raise OSError("웹캠을 열 수 없습니다.")

        print("얼굴 한 명을 카메라에 맞추세요. 'Q' 키로 종료합니다.")
        while True:
            read, frame = camera.read()
            if not read or frame is None or frame.size == 0:
                raise OSError("프레임을 읽을 수 없습니다.")

            faces = detect_faces(detector, frame)
            if len(faces) == 1:
                x, y, width, height = faces[0]
                save_reference(path, frame[y:y + height, x:x + width])
                return True

            cv2.imshow("Capture Face — Q: quit", frame)
            if cv2.waitKey(1) & 0xFF == ord("q"):
                return False
    finally:
        camera.release()
        cv2.destroyAllWindows()


def main():
    if len(sys.argv) != 2 or not is_valid_employee_id(sys.argv[1]):
        print("Usage: python save_face.py <employee_id>", file=sys.stderr)
        return 1

    path = ASSET_DIR / "dataset" / f"{sys.argv[1]}.jpg"
    try:
        path.parent.mkdir(mode=0o700, exist_ok=True)
        if path.exists() or path.is_symlink():
            raise FileExistsError("이미 등록된 사번입니다. 관리자에게 문의하세요.")
        if enroll(path):
            print(f"저장 완료: {path}")
            return 0
    except (OSError, ValueError, cv2.error) as error:
        print(f"얼굴 등록 오류: {error}", file=sys.stderr)
        return 1
    print("얼굴 등록을 취소했습니다.")
    return 1


if __name__ == "__main__":
    sys.exit(main())
