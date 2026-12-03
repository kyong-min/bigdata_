import re
import sys
import cv2
from pathlib import Path

ASSET_DIR = Path(__file__).resolve().parent


def main():
    if len(sys.argv) != 2 or not re.fullmatch(r"[A-Za-z0-9_-]{1,20}", sys.argv[1]):
        print("Usage: python save_face.py <employee_id>", file=sys.stderr)
        sys.exit(1)

    employee_id = sys.argv[1]
    cascade = cv2.CascadeClassifier(str(ASSET_DIR / "haarcascade_frontalface_default.xml"))
    if cascade.empty():
        print("❌ Cascade 로딩 실패!", file=sys.stderr)
        sys.exit(1)

    dataset_dir = ASSET_DIR / "dataset"
    dataset_dir.mkdir(exist_ok=True)

    cap = cv2.VideoCapture(0)
    if not cap.isOpened():
        print("❌ 웹캠을 열 수 없습니다.", file=sys.stderr)
        sys.exit(1)

    print(f"웹캠 시작됨. 얼굴을 카메라에 맞추세요 — 감지되면 자동 저장됩니다. 'Q' 키로 종료.")
    saved = False
    try:
        while not saved:
            ret, frame = cap.read()
            if not ret:
                print("❌ 프레임을 읽을 수 없습니다.", file=sys.stderr)
                break

            gray = cv2.cvtColor(frame, cv2.COLOR_BGR2GRAY)
            faces = cascade.detectMultiScale(gray, 1.3, 5)

            for (x, y, w, h) in faces:
                cv2.rectangle(frame, (x, y), (x + w, y + h), (0, 255, 0), 2)
                face_crop = cv2.resize(frame[y:y + h, x:x + w], (200, 200))
                save_path = dataset_dir / f"{employee_id}.jpg"
                cv2.imwrite(str(save_path), face_crop)
                print(f"✅ 저장 완료: {save_path}")
                saved = True
                break

            cv2.imshow("Capture Face — Q: quit", frame)
            if cv2.waitKey(1) & 0xFF == ord('q'):
                break
    finally:
        cap.release()
        cv2.destroyAllWindows()

    if not saved:
        print("❌ 얼굴 등록에 실패했습니다.")
        sys.exit(1)


if __name__ == "__main__":
    main()
