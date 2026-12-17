# 지점 통합 등록 운영 안내

## 적용 범위

모든 등록 단말과 권한 관리 화면이 같은 MySQL 쓰기 서버의 같은 사원 DB를 사용해야 한다. 서비스용 DB 계정에 등록 권한을 추가하지 않는다. 기존 등록 자료는 아래 절차로 가져와야 타 지점에서 검색된다. 중앙 등록은 동일인 검토용이며 사원에게 다른 지점의 출입권을 부여하지 않는다.

중앙에는 128차원 특징과 검토용 얼굴 JPEG를 별도 AES-256-GCM 암호문으로 보관한다. 사번, 지점, 등록 UUID, 자료 종류를 암호문 검증에 포함한다. 평상시 비교에는 특징만 조회하며 검토와 복구 시에만 해당 사진을 읽는다. 중앙 키를 가진 등록 단말은 타 지점 사진도 복호화할 수 있다. 각 단말을 신뢰할 수 있는 관리 전용 환경으로 격리하고 DB 계정, 키, 실행 코드에 대한 접근을 제한한다. 직접 SQL을 실행할 수 있는 사용자가 승인 앱을 거치지 않고 등록 목록을 조작하는 상황은 이 구조로 방지할 수 없다. 지점별 데이터 분리가 필요하면 별도 중앙 판정 서비스에서만 키와 DB 쓰기 권한을 보유해야 한다.

## 설치

1. 기존 DB는 사원 상태 관리 적용 후 배포 계정으로 [upgrade_face_registry.sql](upgrade_face_registry.sql)을 한 번 실행한다. 새 DB는 전체 초기화 스크립트에 포함되어 있다. MySQL 8.0.29 이상과 InnoDB를 사용한다. 기존 테이블과 사번 열의 정렬 규칙을 확인한다. 트리거 생성 계정은 운영 중에도 유지한다. 다중 쓰기 서버와 지점별 독립 DB는 지원하지 않는다.
신규·기존 DB 모두 위 단계 후 **[upgrade_enrollment.sql](upgrade_enrollment.sql)을 추가 실행**한다. 미적용 시 이력 저장과 새 백업이 실패한다. 기존 등록은 소급해 생체 검증 완료로 간주하지 않는다.

2. 신뢰할 수 있는 단말에서 개인별 등록 계정을 만들고 지점 코드를 연결한다. 예시는 미리 생성된 계정을 사용한다. 계정명은 호스트 간에도 유일하게 지정하고 @를 포함하지 않는다. 지점 코드는 영문, 숫자, 밑줄, 하이픈 1~20자로 지정한다. 원격 계정은 DB에서도 REQUIRE SSL로 제한한다.

```sql
USE employee_access_db;
INSERT INTO face_registrar(login_name, branch) VALUES ('enroll_kim','SEOUL');
GRANT SELECT(emp_id,name,department) ON employee_access_db.employinfo TO 'enroll_kim'@'localhost';
GRANT SELECT(emp_id,employment_status) ON employee_access_db.employee_access TO 'enroll_kim'@'localhost';
GRANT SELECT(enrollment_id) ON employee_access_db.face_enrollment_history TO 'enroll_kim'@'localhost';
GRANT SELECT ON employee_access_db.face_registrar TO 'enroll_kim'@'localhost';
GRANT SELECT, INSERT ON employee_access_db.face_registry TO 'enroll_kim'@'localhost';
GRANT SELECT (enrollment_id) ON employee_access_db.face_review_history TO 'enroll_kim'@'localhost';
GRANT SELECT ON employee_access_db.face_review_history TO 'access_admin'@'localhost';
```

등록 담당자에게 이력의 INSERT, UPDATE, DELETE 권한은 필요 없다. 권한 회수 시 매핑을 비활성화하고 DB 접속 권한과 기존 세션도 회수한다. 접근이 거부되거나 DB 설정이 없으면 로컬 단독 등록으로 전환하지 않는다.

3. 등록 단말의 가상환경에 `python -m pip install 'PyMySQL[rsa]>=1.1.2,<2'`를 설치한다. 기존 OS 그룹 fracs-enrollers 확인도 유지된다.

| 등록 전용 환경변수 | 값 |
|---|---|
| FACE_REGISTRY_HOST | 중앙 서버 DNS 이름 또는 로컬 127.0.0.1 |
| FACE_REGISTRY_PORT / FACE_REGISTRY_DB | 기본 3306 / employee_access_db |
| FACE_REGISTRY_USER | 지점에 매핑된 개인별 MySQL 계정 |
| FACE_REGISTRY_PASSWORD_FILE | 개인별 암호 파일 절대경로. 미지정 시 FACE_REGISTRY_PASSWORD 사용 |
| FACE_REGISTRY_CA | 로컬 이외에서 필수. 신뢰할 CA 파일 경로. 호스트명 검증 사용 |
| FACE_REGISTRY_KEY_FILE | 지점 간 공통인 32바이트 무작위 중앙 키 파일 절대경로 |

키와 암호 파일은 저장소 외부에 두고 POSIX 0600 또는 0400, Windows는 개인 전용 ACL을 사용한다. 중앙 키는 기존 지점별 FACE_KEY_FILE과 분리한다. 비밀 관리 시스템에서 한 번 생성해 승인된 단말에만 제공하고 안전하게 백업한다. 단말마다 별도 중앙 키를 생성하면 비교할 수 없다. 중앙 키를 인증 서버나 GUI 실행 계정에 배포하지 않는다.

## 최초 등록과 이관 구분

- 신규 등록은 무작위 표정 4회와 중립 5회로 진행한다. 얼굴 폭·높이 120픽셀 이상, 기울기와 코 위치, 밝기, 극단 노출 비율, 선명도를 검사한다. 시범 기준이며 마스크 등 가림은 담당자가 직접 확인한다. 사원증은 촬영·저장하지 않는다.
- 성공한 등록은 face_enrollment_history에 사번, 지점, 계정, 등록 UUID, 시각, 방식이 남는다. LIVE_9_BADGE는 신뢰 단말 앱의 확인 결과다. DB 세션 변수는 독립적인 생체 증명이 아니므로 직접 SQL을 실행할 수 있는 계정이나 변조된 단말을 신뢰할 수 없는 환경에서는 중앙 서비스 분리 전 배포하지 않는다.
- sync 및 migrate로 미등록 사진을 가져오려면 DB 관리자가 승인된 이관 계정을 face_importer(login_name)에 한시적으로 추가한다. 완료 직후 해당 행을 삭제한다. 이관 건은 LEGACY_IMPORT로 구분된다. 일반 등록 계정은 이 목록에 넣지 않는다. 복구 후 이관 허용 목록은 비워진다.

## 전환과 장애 복구

- 기존 등록을 일시 중지하고 지점별로 사원 명부 및 상태를 확인한다. ACTIVE 상태의 정식 사번만 신규 등록 가능하다. 기존 휴직자 등 미동기화 파일은 임의로 활성화하거나 삭제하지 말고 담당자가 처리한다.
- 지점별로 `python fracs/face_store.py sync`를 실행한다. 기존 .face 파일은 변경하지 않는다. 한 사람씩 반영하며 중단 후 재실행할 수 있다. 이미 같은 사번이 다른 지점에 있거나 원본이 다르면 자동으로 덮어쓰지 않는다. 각 지점의 미반영 자료를 확인한 뒤 `python fracs/duplicates.py`로 전체 중앙 목록을 점검한다.
- 모든 지점의 기존 자료 이관이 끝난 뒤 `python fracs/save_face.py EMP001`로 등록한다. 지점 전체 등록 목록이 검토 중 바뀌면 다시 시도한다. 승인은 모든 후보 확인 후 중앙 등록과 함께 커밋된다. 승인 기록에는 양측 지점·사번, 유사도, DB 로그인 계정, 승인 시각, 등록 UUID와 신원 대조 확인 코드가 포함된다. 자유 입력 사유나 사진은 이력에 넣지 않는다.
- 중앙 커밋 후 지점 파일 쓰기가 실패하면 사번과 지점을 확인하고 원래 등록 지점에서 `python fracs/face_store.py restore --employee EMP001`을 실행한다. 기존 파일은 덮어쓰지 않는다. DB와 파일시스템은 하나의 원자적 트랜잭션이 아니다.
- 퇴사는 관리 프로시저로 처리한다. RESIGNED 전환과 함께 중앙 사진과 특징을 삭제하며 승인 이력은 유지한다. 로컬 파일은 기존 서버 정리 작업에서 제거한다. 사내 보존 기한에 맞춰 이력과 DB 백업·복제 로그에 별도 접근 및 파기 정책을 적용한다.
- 관리자 GUI의 EMPLOYEE_DB_URL은 같은 중앙 DB를 사용한다. 운영 전 DB 백업과 복원 훈련을 별도로 수행한다.

## 통합 검증

macOS 개발 환경에서 `bash tests/registry_mysql.sh`를 실행한다. /usr/local/mysql, JDK 24, 테스트용 ORL ZIP, 로컬 .venv, 등록 그룹 권한과 Swing 세션이 필요하다. 임시 DB의 43489 포트와 임시 키, 두 계정만 사용한다. 실제 SFace 비교로 차단과 검토 구간을 검증하며 관리자 클릭은 모의 승인한다. DB 강제 실패는 제어된 0.45 점수로 검사한다. 동시 등록, 이력 강제 실패, 원본 복구, 퇴사 후 삭제와 MySQL 재시작 후 GUI 이력 조회를 검증한다.
