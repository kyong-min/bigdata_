import base64
import sys

import cv2

if __package__:
    from . import face_store, enrollment, registration_client as api
    from .face_common import ASSET_DIR, is_valid_employee_id
else:
    import face_store, enrollment, registration_client as api
    from face_common import ASSET_DIR, is_valid_employee_id


def enroll(path):
    face_store.enrollment_access.require_admin()
    started = api.start(path.stem)
    employee = started["employee"]
    print("화면에 따라 표정을 지어 주세요. 자동 촬영 9장, Q로 취소")
    with enrollment.liveness.open_model() as model:
        camera = cv2.VideoCapture(0)
        try:
            if not camera.isOpened():
                raise OSError("웹캠을 열 수 없습니다.")
            frames = enrollment.capture(camera, model, path.stem, started["poses"])
        finally:
            camera.release()
            cv2.destroyAllWindows()
    if not frames:
        return False
    result = api.review(started, frames)
    del frames
    jpeg = base64.b64decode(result["jpeg"], validate=True)
    if not enrollment.confirm(employee, jpeg):
        return False
    api.publish(path, result, jpeg)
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
