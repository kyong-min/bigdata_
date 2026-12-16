import sys

import cv2

if __package__:
    from . import face_store
    from .face_common import ASSET_DIR, FACE_SIZE, detect_faces, is_valid_employee_id, load_face_detector
else:
    import face_store
    from face_common import ASSET_DIR, FACE_SIZE, detect_faces, is_valid_employee_id, load_face_detector


def save_reference(path, face):
    resized = cv2.resize(face, FACE_SIZE)
    encoded, jpeg = cv2.imencode(".jpg", resized)
    if not encoded:
        raise OSError("얼굴 이미지를 인코딩할 수 없습니다.")

    face_store.store(path, jpeg.tobytes(), interactive=True)


def enroll(path):
    face_store.enrollment_access.require_admin()
    detector = load_face_detector()
    camera = cv2.VideoCapture(0)
    try:
        if not camera.isOpened():
            raise OSError("웹캠을 열 수 없습니다.")

        print(f"등록 사번 {path.stem}과 본인을 확인한 뒤 Enter로 저장하거나 Q로 취소하세요.")
        while True:
            read, frame = camera.read()
            if not read or frame is None or frame.size == 0:
                raise OSError("프레임을 읽을 수 없습니다.")

            faces = detect_faces(detector, frame)
            preview = frame.copy()
            ready = len(faces) == 1
            if ready:
                x, y, width, height = faces[0]
                cv2.rectangle(preview, (x, y), (x + width, y + height), (0, 240, 0), 2)
            hint = "ENTER: save" if ready else "Show exactly one face"
            cv2.putText(preview, f"{path.stem} | {hint} | Q: cancel", (8, 25),
                        cv2.FONT_HERSHEY_SIMPLEX, .55, (0, 240, 255), 2)
            cv2.imshow("Face enrollment", preview)
            key = cv2.waitKey(30) & 0xFF
            if key in (ord("q"), ord("Q"), 27):
                return False
            if ready and key in (10, 13):
                cropped = frame[y:y + height, x:x + width].copy()
                break
    finally:
        camera.release()
        cv2.destroyAllWindows()
    print("기존 등록 얼굴과 비교 중입니다. 검토 창이 뜨면 사번과 신분증을 확인하세요.")
    save_reference(path, cropped)
    return True


def main():
    if len(sys.argv) != 2 or not is_valid_employee_id(sys.argv[1]):
        print("Usage: python save_face.py <employee_id>", file=sys.stderr)
        return 1

    path = ASSET_DIR / "dataset" / f"{sys.argv[1]}.face"
    try:
        face_store.enrollment_access.require_admin()
        path.parent.mkdir(mode=0o700, exist_ok=True)
        face_store.cipher()
        legacy = path.with_suffix(".jpg")
        if legacy.exists() or legacy.is_symlink():
            raise ValueError("기존 JPG를 먼저 암호화하세요.")
        if path.exists() or path.is_symlink():
            raise FileExistsError("이미 등록된 사번입니다. 관리자에게 문의하세요.")
        with face_store.registry.session() as central:
            if any(emp.lower() == path.stem.lower() for emp in central.rows):
                raise FileExistsError("이미 중앙 등록된 사번입니다.")
        if enroll(path):
            print("암호화 저장 완료")
            return 0
    except (OSError, ValueError, RuntimeError, cv2.error) as error:
        print(f"얼굴 등록 오류: {error}", file=sys.stderr)
        return 1
    print("얼굴 등록을 취소했습니다.")
    return 1


if __name__ == "__main__":
    sys.exit(main())
