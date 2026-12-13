import sys

import cv2

if __package__:
    from .face_common import detect_faces, load_face_detector
else:
    from face_common import detect_faces, load_face_detector


def main():
    try:
        detector = load_face_detector()
        camera = cv2.VideoCapture(0)
        try:
            if not camera.isOpened():
                raise OSError("웹캠을 열 수 없습니다.")

            while True:
                read, frame = camera.read()
                if not read or frame is None or frame.size == 0:
                    raise OSError("프레임을 읽을 수 없습니다.")

                for x, y, width, height in detect_faces(detector, frame):
                    cv2.rectangle(frame, (x, y), (x + width, y + height), (255, 0, 0), 2)

                cv2.imshow("Face Detection Test", frame)
                if cv2.waitKey(1) & 0xFF == ord("q"):
                    return 0
        finally:
            camera.release()
            cv2.destroyAllWindows()
    except (OSError, ValueError, cv2.error) as error:
        print(f"웹캠 미리보기 오류: {error}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
