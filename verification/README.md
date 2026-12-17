# 얼굴 인증 오프라인 검증

2026-12-16 · 로컬 Mac · OpenCV 5.1.0 · 판정값 0.50 초과. [집계 원본](results.json)

사원 자료나 운영 DB를 사용하지 않았다. 표본이 작고 같은 사람을 여러 번 비교했으므로 아래 비율을 사원 인식률이나 운영 보증치로 해석할 수 없다.

| 입력 | 결과 | 주의점 |
|---|---|---|
| ORL 40명 | 본인 355/360, 타인 0/14,040 통과 | 원본 특징만 쓴 353건 대비 +2건. 같은 자료에서 개선안을 선택했으므로 독립 평가가 필요하다. |
| Yale 15명 | 안경 14/14, 미착용 8/8 통과 | normal과 픽셀이 같은 1장과 7장을 각각 제외했다. normal의 안경 착용 여부는 통제하지 않았다. |
| Yale 실제 조명 | 정면 14/14, 왼쪽 15/15, 오른쪽 15/15 | 정면 1명은 해당 파일명 없음. |
| Yale 합성 노출 | 어둡게 14/14, 밝게 14/14 | sad 원본에 0.22배, 1.65배 적용. 실제 야간 노이즈와 역광은 미검증. |
| 사진 9장 묶음 | 신원 비교만 15/15, 표정 포함 0/15 | 실시간 응답이 아닌 정지 사진 조합. 정상 사용자 성공률은 측정할 수 없다. |
| 반복 정지 사진 | 15건 모두 거부 | 실제 인쇄물 촬영과 다르다. |
| 밝기 변형을 포함한 사진 조합 | 수정 전 4/15 통과, 수정 후 0/15 | 동일한 사례를 재검증했다. 중복 없는 별도 조합은 0/14 통과. |
| 합성 인물 동영상 | 81개 요청 순서에서 모두 거부 | 단일 영상의 동일한 9프레임을 반복 사용했다. 독립 영상 81개가 아니다. |

좌우 반전 특징과 원본 특징을 정규화해 결합했다. 같은 JPEG 및 밝기 변화만 있는 매우 유사한 화면을 차단한다. 이 검사는 정지된 사용자에게 오거부를 일으킬 수 있으며 실제 카메라 출처를 증명하지 않는다. 9장 모두 얼굴과 요청 표정이 일치해야 한다. 등록된 실제 사용자의 정상 통과와 접근성, 화면 재촬영, 인쇄물 및 합성 영상에 대한 독립 검증 전에는 출입을 얼굴만으로 승인하지 않는다.

## 시간 측정

Yale 15묶음의 JPEG 해석, MediaPipe 모델 열기와 추론, 9장 특징 비교의 중앙값 163.6ms, 95백분위 168.5ms. SFace는 미리 로드했고 조기 종료 없이 계산했다. 프로세스 실행과 키 복호화, RMI, DB, 카메라는 제외했다. 기본 안내 시간은 9초, 천천히 촬영은 15.3초다. 두 모드 모두 같은 9장 검사를 거친다. 현장에서는 ClientMain의 Authentication timing 로그로 사번 입력과 시작 버튼을 누른 후부터 응답까지 준비·촬영, 서버 왕복, 합계를 측정한다. 사용자 입력 대기와 오류로 중단한 요청은 제외된다.

## 재현 방법

운영 환경과 분리한 Python 환경에서 기존 패키지와 Pillow를 설치한다. 시험용 자료는 배포하지 않는다.

- Olivetti Research Laboratory [ORL](https://www.cl.cam.ac.uk/Research/DTG/attarchive/pub/data/att_faces.zip)을 output/att_faces.zip에 둔다.
- [Yale 자료가 포함된 저장소](https://codeload.github.com/KarthikSuresh98/Face_Recognition/zip/HEAD)를 output/pilot/yale.zip에 둔다. 시험 ZIP SHA-256은 7b079d5441ec150726b70ccc8a3c6b7b34219e87b2b4ed65533fea2ddc0a3cc2.
- [합성 인물 클립](https://github.com/hazelwolf/talking-avatars-mlx/blob/HEAD/assets/sample_avatar.mp4)을 output/pilot/avatar.mp4에 둔다. SHA-256은 9829e38aa93dfface99b6b5f9462fbe73e0bf21d4732011dbafc28859fe064f8.

```sh
python fracs/benchmark_orl.py output/att_faces.zip
python fracs/benchmark_conditions.py
python -m unittest discover -s fracs -p 'test_*.py'
```

## 회사 배포 검토

| 구성요소 | 확인한 조건 |
|---|---|
| [YuNet](https://github.com/opencv/opencv_zoo/blob/main/models/face_detection_yunet/LICENSE) | MIT. 배포 시 저작권 및 허가 문구 유지. |
| [SFace](https://github.com/opencv/opencv_zoo/tree/main/models/face_recognition_sface) | Apache 2.0. 라이선스와 관련 고지 유지, 수정 파일 표시, 해당 NOTICE 포함. |
| [MediaPipe](https://github.com/google-ai-edge/mediapipe/blob/master/LICENSE) | 코드 Apache 2.0. [BlazeFace](https://storage.googleapis.com/mediapipe-assets/MediaPipe%20BlazeFace%20Model%20Card%20%28Short%20Range%29.pdf), [FaceMesh V2](https://storage.googleapis.com/mediapipe-assets/Model%20Card%20MediaPipe%20Face%20Mesh%20V2.pdf), [Blendshape V2](https://storage.googleapis.com/mediapipe-assets/Model%20Card%20Blendshape%20V2.pdf) 모델 카드에도 Apache 2.0 표기. 사용 중인 float16/1 번들의 메타데이터 및 개별 파일과 카드의 정확한 대응과 추가 고지는 배포 전 확인 필요. |
| 등록 미리보기 Haar XML | 파일 헤더의 Intel 고지 및 면책문 유지. Intel 명칭을 무단 홍보에 사용하지 않는다. |

[고지문 사본](../licenses/)을 포함한다. 위 라이선스는 상업적 사용을 허용하나 회사 배포 최종 승인을 뜻하지 않는다. 시험 자료의 이용 권한은 모델과 별개다. 외부 재배포, 상업적 추가 활용 전에 자료별 권한을 확인한다. OpenCV 빌드와 기타 전이 의존성, 임직원 생체정보 처리 적법성은 별도 검토 대상이다.

## 동일인 중복 등록 검증

`python fracs/benchmark_duplicates.py output/att_faces.zip`을 두 차례 실행해 같은 결과를 확인했다. ORL 40명의 1번 사진으로 비교 목록을 구성하고, 2~10번도 등록용과 동일하게 200×200 JPEG로 변환했다. 인증용 단일 비교 실험과 전처리가 다르다.

| 신규 등록 시나리오 | 차단 | 검토 | 후보 없음 |
|---|---:|---:|---:|
| 본인이 이미 등록된 360건 | 353 | 5 | 2 |
| 같은 360건에서 본인 제외, 나머지 39명과 비교 | 0 | 9 | 351 |

동일인 후보를 찾은 358건 모두 해당 인물이 첫 번째 후보였다. 이 수치는 관리자 검토 이전의 후보 탐지율이며 최종 차단율이 아니다. 두 번째 실험의 다른 사람 검토 비율은 2.50%다. 같은 공개 자료의 반복 측정이며 실제 사원과 더 큰 비교 목록에서는 오탐과 누락이 달라질 수 있다.

Swing 버튼 자동 검증은 프로젝트 루트에서 다음과 같이 실행한다. 테스트는 합성 이미지를 사용하며 사진을 등록하지 않는다.

```sh
mkdir -p output/review-test
javac -encoding UTF-8 -d output/review-test fracs/EnrollmentReview.java fracs/DuplicateReview.java fracs/DuplicateReviewTest.java
java -cp output/review-test DuplicateReviewTest
```
