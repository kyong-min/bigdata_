# Employee Face Access Prototype

A Java Swing client requests a one-time expression sequence for an employee ID and submits nine webcam frames to a Java RMI service. The server checks the employee in MySQL, runs the Python face matcher on the submitted image, and writes the verification result to MySQL before returning it to the client.

Use this repository for local demonstrations with synthetic or consented test data. The matcher uses YuNet and SFace with a MediaPipe expression challenge. It is unsuitable as the sole control for physical access.

## Project layout

| Path | Purpose |
| --- | --- |
| `src/client/ClientMain.java` | Webcam capture and authentication dialog |
| `src/client/RmiClient.java` | Legacy webcam entry point |
| `src/server/ServerMain.java` | RMI registry and service startup |
| `src/server/AuthServiceImpl.java` | Employee lookup, subprocess execution, and access logging |
| `src/launcher/SystemLauncher.java` | Starts the server and Swing client in one JVM |
| `src/server/AccessRepository.java` | Parameterized employee lookup and audit insert |
| `src/util/DBUtil.java` | JDBC connection pool |
| `src/util/DBTest.java` | Database connectivity and employee lookup check |
| `fracs/` | Python matcher, Haar cascade, and optional webcam scripts |
| `DB/employee_access_db.sql` | MySQL schema bootstrap |

## System architecture

```mermaid
flowchart TD
    subgraph CLIENT["Client (Java)"]
        CM["ClientMain\nWebcam capture · Swing UI"]
        RC["RmiClient\nWebcam alias"]
        SL["SystemLauncher\nCombined startup"]
    end

    subgraph RMI["RMI · localhost:1099"]
        IF["«interface» AuthService\nbeginChallenge / verifyChallenge"]
    end

    subgraph SERVER["Server · AuthServiceImpl"]
        V["① Input validation\nID format · JPEG ≤ 5 MiB · dimensions ≤ 4096 × 4096"]
        SEM["② Semaphore\nmax 4 concurrent · 2s timeout"]
        FIND["③ findUnlockedEmployee()\nPreparedStatement"]
        MATCH["④ matchFace()\nstdin → subprocess"]
        REC["⑤ recordAccess()\nPreparedStatement"]
    end

    subgraph PY["Python · auth_face.py"]
        PIPE["MediaPipe expression check + YuNet detection\nSFace aligned embedding\nCosine similarity > 0.50"]
        DS[("fracs/dataset/{emp_id}.face\nreference image")]
    end

    subgraph DB["MySQL · employee_access_db"]
        EI[("employinfo\nemp_id · name · department")]
        LK[("auth_lockout\nrecent failures · lock deadline")]
        AL[("accesslog\nemp_id · result · timestamp")]
    end

    CM -- "challenge + 9 JPEGs" --> IF
    RC -- "challenge + 9 JPEGs" --> IF
    SL -. starts .-> CM

    IF --> V --> SEM --> FIND
    FIND -- "SELECT emp_id" --> EI
    FIND --> POLICY[("employee_access")]
    REC -- "recheck before commit" --> POLICY
    FIND --> LK
    FIND --> MATCH
    MATCH -- "python auth_face.py --live emp_id poses" --> PIPE
    DS -- "load reference" --> PIPE
    PIPE -- "exit 0=match / exit 3=no match / exit 2=error" --> MATCH
    MATCH --> REC
    REC -- "lock and update" --> LK
    REC -- "INSERT success / fail" --> AL
    REC -- "boolean" --> IF
    IF -- "auth result" --> CM
```

**Authentication flow**

1. Client obtains a one-time challenge via RMI and captures nine JPEG frames
2. Server validates the input format and size, then acquires a semaphore slot (max 4 concurrent)
3. `employinfo` table is queried to confirm the employee exists, is ACTIVE and has an explicit access grant
4. The server streams the length-prefixed JPEG sequence to `auth_face.py` through stdin
5. For each frame, the script checks the requested expression with MediaPipe, detects and aligns the face using YuNet landmarks, extracts an SFace embedding, and compares it to the stored reference using cosine similarity
6. The result is written to `accesslog` and returned to the client as a boolean

## Local setup

1. Install JDK 21, Eclipse, MySQL 8, Python, and the OpenCV Java bindings. Import the repository as an existing Eclipse project. Put `mysql-connector-j-9.3.0.jar`, `HikariCP-6.3.0.jar`, `slf4j-api-2.0.17.jar`, and `slf4j-jdk14-2.0.17.jar` in the project’s `lib/` directory. In **Project Properties → Java Build Path**, point the OpenCV entry to your local OpenCV 4.10.0 JAR. Set `-Djava.library.path=<OpenCV native library directory>` in the Swing client's VM arguments. Match the OpenCV JAR and native library to your OS and architecture.
2. Initialize the schema and add a synthetic test employee. The bootstrap creates missing tables and preserves existing rows.

   ```sh
   mysql -u root -p -e "CREATE DATABASE IF NOT EXISTS employee_access_db"
   mysql -u root -p employee_access_db < DB/employee_access_db.sql
   mysql -u root -p employee_access_db -e "INSERT INTO employinfo (emp_id, name) VALUES ('demo01', 'Demo User')"
   ```

3. Give the application account `SELECT` on `employinfo` and `employee_access` and `INSERT` on `accesslog`, plus `SELECT, INSERT, UPDATE` on `auth_lockout`. Configure these environment variables in the Eclipse launch configuration for the server or combined launcher. Use the same DB variables for `util.DBTest`.

   | Variable | Value |
   | --- | --- |
   | `EMPLOYEE_DB_PASSWORD` | Service password when no file or prompt is used |
   | `EMPLOYEE_DB_PASSWORD_FILE` | Absolute path to a UTF-8 password file outside the repository. On POSIX, restrict access to the owner (0600 or 0400). |
   | `EMPLOYEE_DB_USER` | Defaults to `project_user` |
   | `EMPLOYEE_DB_URL` | Defaults to `jdbc:mysql://localhost:3306/employee_access_db`. JDBC connect and socket timeouts default to 5 seconds. |
   | `FACE_PYTHON` | Path to the Python executable used by the server. Defaults to the project `.venv` interpreter, then `python` on `PATH`. |

4. Create a Python environment and install the matcher dependencies. Set `FACE_PYTHON` to the full path of that environment's interpreter.

   ```sh
   python -m venv .venv
   # Windows PowerShell
   .\.venv\Scripts\python.exe -m pip install mediapipe==1.4.0 opencv-contrib-python numpy cryptography
   # macOS or Linux
   ./.venv/bin/python -m pip install mediapipe==1.4.0 opencv-contrib-python numpy cryptography
   ```

   Install both OpenCV Zoo files in `fracs/` under their original filenames. [YuNet 2023mar](https://media.githubusercontent.com/media/opencv/opencv_zoo/main/models/face_detection_yunet/face_detection_yunet_2023mar.onnx) and [SFace 2021dec](https://media.githubusercontent.com/media/opencv/opencv_zoo/main/models/face_recognition_sface/face_recognition_sface_2021dec.onnx) are excluded from Git. See `fracs/identity.py` for pinned SHA-256 values. Enrollment preview uses Haar, then requires successful YuNet alignment and SFace extraction from the JPEG before saving. Validate existing encrypted references with `server.ServerMain --check` before deployment. A reference that cannot be aligned must be re-enrolled. There is no fallback to pixel matching.

   Download the [Google Face Landmarker model](https://storage.googleapis.com/mediapipe-models/face_landmarker/face_landmarker/float16/1/face_landmarker.task) to `fracs/face_landmarker.task` on the server. This binary is excluded from Git. The matcher verifies its SHA-256 before use. Run `python -m unittest fracs.test_auth_face fracs.test_liveness` with the configured interpreter to check the installation and warm up library caches.

5. Configure the enrollment group, then provision the key (see below). Limit enrollment to administrators and grant the server permission to read and delete retired files. Existing files are never overwritten by the enrollment tool. For re-enrollment, verify identity independently, suspend access and have an administrator retire the previous reference first. Use a filesystem supporting hard links.
   Run `python fracs/save_face.py <employee_id>` to enroll from a webcam, after provisioning the key as described below. Use the exact ID stored in `employinfo`. IDs can contain up to 20 ASCII letters, digits, underscores, and hyphens. Reference images and generated captures are excluded from Git. The standalone `fracs/face_test.py` script previews webcam detection and exits when you press `q`.

## 재직 상태와 출입 권한 관리

재직(ACTIVE)과 출입 허용(ALLOW)이 모두 필요합니다. 상태 미지정, 휴직(LEAVE), 퇴사(RESIGNED), 출입 정지(DENY)는 출입을 차단합니다. 인증 서버는 얼굴 비교 전과 결과를 저장하는 트랜잭션 안에서 다시 확인합니다. 권한 거부는 얼굴 불일치 횟수에 더하지 않습니다. 권한 허용은 기존 인증 실패 잠금을 해제하지 않습니다.

### 설치 및 전환

MySQL 8.0.29 이상에서 mysql 클라이언트로 실행합니다. 새 DB에는 `DB/employee_access_db.sql`에 포함돼 있습니다. 기존 DB에서는 잠금 테이블 적용 후 `DB/upgrade_employee_access.sql`을 실행합니다. 기존 사원번호 열의 문자셋과 정렬 규칙이 일치해야 합니다. 프로시저 소유자는 유지되는 배포 계정을 사용합니다. 같은 이름의 기존 프로시저는 교체하지 않습니다.

실제 서비스 계정과 개인별 권한 관리자 계정에 맞게 아래 예시를 조정합니다. 얼굴 등록용 OS 그룹은 출입 권한 변경 권한을 부여하지 않습니다. 인증 서버에는 관리 프로시저 실행이나 정책 쓰기 권한을 주지 않습니다.

```sql
USE employee_access_db;
GRANT SELECT ON employee_access_db.employee_access TO 'project_user'@'localhost';
GRANT EXECUTE ON PROCEDURE employee_access_db.manage_employee_access TO 'access_admin'@'localhost';
GRANT SELECT (emp_id, name, department) ON employee_access_db.employinfo TO 'access_admin'@'localhost';
GRANT SELECT ON employee_access_db.employee_access TO 'access_admin'@'localhost';
GRANT SELECT ON employee_access_db.employee_access_history TO 'access_admin'@'localhost';
```

**새 서버로 전환하기 전에** 인사 명부와 대조해 기존 사원별 상태 및 허용 여부를 지정합니다. 기존 서버는 이 정책을 검사하지 않으므로 전환 중 출입을 별도 통제합니다. 다음 조회는 사원 조회 권한이 있는 배포 담당자가 실행합니다.

```sql
SELECT COUNT(*) AS unassigned FROM employinfo e
LEFT JOIN employee_access p ON p.emp_id=e.emp_id WHERE p.emp_id IS NULL;
```

### 관리자 명령

개인별 DB 계정으로 별도 연결에서 실행합니다. 각 호출은 자체 트랜잭션으로 변경 전후 상태, 접속 계정, 사유와 시간을 함께 저장합니다. 사번 대소문자는 DB와 일치해야 합니다. 사유에 민감한 인사 정보를 입력하지 마세요.

데모 사원의 최초 출입 승인 예시입니다.

```sql
CALL manage_employee_access('demo01','ACTIVE','입사 확인');
CALL manage_employee_access('demo01','ALLOW','출입 승인');
SELECT * FROM employee_access WHERE emp_id='demo01';
SELECT * FROM employee_access_history WHERE emp_id='demo01' ORDER BY change_id DESC;
```

| 작업 | 명령 예시와 결과 |
| --- | --- |
| 일시 정지 | `CALL manage_employee_access('demo01','DENY','출입 정지');` 재직 상태 유지 |
| 휴직 | `CALL manage_employee_access('demo01','LEAVE','휴직 발령');` 허용 해제 |
| 복직 | `CALL manage_employee_access('demo01','ACTIVE','복직 확인');` 이후 ALLOW 별도 실행 |
| 퇴사 | `CALL manage_employee_access('demo01','RESIGNED','퇴사 발령');` 해당 사번 재활성화 차단 |

### 관리자 화면

Eclipse에서 `admin.AccessAdmin`을 Java Application으로 실행합니다. 서버와 같은 `EMPLOYEE_DB_URL`을 설정하고 위 권한을 가진 개인별 MySQL 계정으로 로그인합니다. 비밀번호를 파일에 저장하지 않습니다. 다른 계정으로 로그인하려면 창을 닫고 다시 실행하세요.

1. 사번, 이름 또는 부서를 검색하고 행을 클릭합니다. 열 제목으로 정렬할 수 있습니다.
2. 변경 사유를 입력하면 가능한 작업만 활성화됩니다. 복직 후에는 출입 허용을 별도로 처리합니다.
3. 퇴사 처리는 사번 재입력이 필요합니다. 퇴사는 되돌릴 수 없으며 재입사 시 새 사번으로 등록합니다. 처리 중 연결이 끊겼다면 새로고침으로 결과를 먼저 확인합니다.

### 퇴사자 얼굴 파일 자동 폐기

서버 실행 전 DB와 등록 폴더가 같은 환경인지 확인합니다. **서버가 시작되면 기존 퇴사자 파일도 삭제합니다.** 관리 화면과 SQL 모두 퇴사가 커밋되는 순간 출입이 차단됩니다. 서버는 시작 시점과 이후 30초 간격으로 퇴사 및 차단 상태인 사번을 조회해 로컬 `fracs/dataset`의 해당 `.face`, `.jpg`를 삭제합니다. 서버가 꺼져 있으면 다음 기동 시 처리합니다. 점검 전용 `--check`에서는 삭제하지 않습니다.

삭제 실패 시 서버 경고 로그를 확인하세요. 다음 주기에 재시도합니다. 심볼릭 링크는 따라가지 않습니다. 기동 전 등록 파일 검사가 실패하면 원인을 해결해야 자동 폐기가 작동합니다. 서비스 계정에 대상 디렉터리의 파일 삭제 권한이 필요합니다. POSIX에서 디렉터리 쓰기 권한은 파일 생성도 허용하므로 전용 서비스 계정과 접근 제어를 사용합니다. 테스트는 반드시 임시 DB와 격리된 등록 폴더를 함께 사용합니다.

폐기는 파일 시스템의 일반 삭제입니다. 백업, 스냅샷, 별도 검증 데이터, 다른 장비의 사본에는 별도 보관·폐기 정책을 적용합니다. 사원 정보와 출입·변경 이력은 보존합니다.

## 시작 전 자가진단

프로젝트 루트에서 실행합니다. Eclipse에서 메인 클래스는 `server.ServerMain`이며 아래 옵션을 Program arguments에 입력합니다.

| 실행 옵션 | 동작 |
| --- | --- |
| `--check --prompt` | 서비스 계정 암호를 창에서 한 번 입력해 점검하고 종료 |
| `--check` | 설정된 계정으로 점검하고 종료 |
| `--prompt` | 암호 입력 후 점검을 통과하면 서버 시작 |
| 옵션 없음 | 설정된 계정으로 점검을 통과하면 서버 시작 |

일회 입력, 비밀번호 파일, 환경변수 순으로 사용합니다. 파일을 지정한 경우 읽기 오류가 발생하면 기동을 중단합니다. JDBC 주소에 비밀번호를 넣지 마세요. `util.DBTest`는 DB만 검사합니다. `launcher.SystemLauncher`도 인증 서버 시작 전에 자동 검사합니다.

- DB는 서비스 계정으로 연결하고 쓰기 가능 여부, 필수 테이블과 열, InnoDB 사용 여부를 확인합니다. 일반 EXPLAIN으로 SQL 권한을 검사하며 출입 기록이나 잠금 정보를 생성하지 않습니다. 실제 커밋 성공을 보장하지는 않습니다.
- 1045는 계정·비밀번호·접속 호스트, 1142/1143은 권한, 1146/1054는 테이블·열 설정을 점검합니다. 서버에는 서비스 계정을 사용합니다.
- Python은 암호화 키 접근, 검출기 로딩, 생체 감지 모델 추론, 등록 파일 복호화를 검사합니다. 등록 자료가 없으면 경고하고 계속합니다. 이 경우 키가 기존 자료와 일치하는지는 확인할 수 없습니다. 모델 오류, 키 오류, 손상된 등록 파일, 45초 시간 초과 시 서버가 시작되지 않습니다.
- 점검 전용 모드에서는 포트와 웹캠을 열지 않습니다. 실제 서버 실행 시 포트 사용 중 오류가 발생할 수 있습니다.

## Run the demo

1. Set the working directory to the repository root and run `server.ServerMain` in Eclipse. Wait for `Server is ready`. The clients look up `AuthService` locally on port 1099. The registry and service listen on IPv4 loopback (`127.0.0.1`). Client sockets allow up to three seconds to connect and 45 seconds of inactivity while reading a response. A client timeout does not cancel an operation already running on the server.
2. Run `client.ClientMain` or start both components with `launcher.SystemLauncher`. Enter the employee ID and press 촬영 시작. Hold each expression until the beep. Standard prompts total 9 seconds (1.2 seconds for setup and each action, 0.75 seconds for each neutral return). Select 천천히 촬영 for 15.3 seconds. Camera startup, frame timing and server processing add to these durations. Enable sound for the eyes-closed prompt. The legacy file client now rejects file arguments.
3. Check `accesslog` after completing a challenge. Successful matches and rejections for registered employees are recorded as `success` and `fail`. The database supplies the timestamp. Unknown IDs return a rejection without an employee log row. Missing or unreadable enrollment images produce a service error without incrementing the employee lockout counter. Infrastructure and audit-write failures appear as errors in the client.

The webcam client encodes JPEGs in memory. The server accepts up to 5 MiB total per sequence, runs up to four requests concurrently, and gives each matcher process 15 seconds to finish. The server requires both an exact response line (True or False) and the corresponding exit code. Deploy Java and Python together. The standalone offline diagnostic command `python fracs/auth_face.py <image_path> <employee_id>` exits with status `0` for a match, `3` for a rejection, and `2` for a handled invocation or matcher error.


## 기존 DB에 잠금 유지 기능 적용

1. 서버 교체 전에 관리자 계정으로 기존 DB에 `DB/upgrade_auth_lockout.sql`을 실행합니다. 기존 행을 지우지 않고 잠금 테이블만 추가합니다. 기존 `employinfo.emp_id` 문자셋과 정렬 규칙이 새 외래 키 열과 일치해야 합니다.
2. 실제 서비스 계정과 호스트에 맞춰 아래 권한을 추가한 후 새 서버를 배포합니다. 테이블이나 권한이 없으면 인증은 오류로 중단됩니다.

   ```sql
   GRANT SELECT, INSERT, UPDATE ON employee_access_db.auth_lockout TO 'project_user'@'localhost';
   ```

3. 이전 버전의 메모리 상태는 자동 이관되지 않습니다. 최초 전환 시 필요한 경우 기존 인증 요청을 중지하고 10분의 실패 집계 기간이 지난 뒤 전환합니다. 이후에는 DB에 커밋된 상태가 유지됩니다. 모든 서버가 같은 쓰기 DB를 사용해야 합니다.

최근 실패 시각 4개와 잠금 만료 시각은 DB 기준 유닉스 마이크로초로 저장됩니다. 10분 이내 5번째 실패 때 누적을 비우고 5분 동안 잠급니다. 잠긴 동안의 요청은 잠금을 연장하지 않습니다. 성공하면 실패 기록을 초기화합니다. 잠금 상태 갱신과 출입 기록은 한 트랜잭션으로 커밋됩니다. DB 오류로 롤백된 시도는 집계되지 않습니다.

## Database operation

The server reuses up to four JDBC connections. Lookup and audit writing each borrow a connection and return it immediately. Face matching runs without a borrowed connection. Waiting for a connection and executing a statement each have a five-second timeout. If the audit insert fails, the client receives a service error. An insert is never retried automatically because a lost response can leave the commit outcome unknown.

On an existing database initialized using the original dump, run `DB/upgrade_accesslog_index.sql` once to replace the employee-only index with `(emp_id, access_time, log_id)`. The bootstrap already creates this index for a new database. Use an authorized reader account for the corresponding history query:

```sql
SELECT log_id, access_time, access_result
FROM accesslog
WHERE emp_id = 'demo01'
ORDER BY access_time DESC, log_id DESC
LIMIT 50;
```


## Security checks

The RMI interface exposes face authentication only. Read access history through an authorized MySQL account. Requests for the same registered employee are processed one at a time, using the canonical employee ID returned by MySQL for the five-failure lockout. Five failures within any ten-minute window lock that ID for five minutes across server restarts using MySQL time. The service rejects non-JPEG input and JPEGs over 4096 pixels on either axis. The RMI object filter caps image arrays at 5 MiB during unmarshalling.

Without DB credentials, `test.AuthInputValidationTest` checks startup refusal only. For the full RMI suite use a disposable MySQL schema with the project tables, `EMPLOYEE_DB_URL=jdbc:mysql://127.0.0.1:<port>/auth_lockout_test`, service credentials, a configured matcher and TCP port 1099 free.

The SFace cosine threshold (> 0.50) is a pilot setting and has not been calibrated on a representative employee dataset. Expression thresholds are also uncalibrated.

## Active challenge limitations

The server binds a random token to the employee and four random actions (close both eyes, open mouth or smile), alternating with neutral frames. Tokens expire after 35 seconds and are consumed on submission. Each frame must match the enrolled portrait and the requested pose. Missing dependencies or a bad model cause a service error. A rejected sequence counts as one failed match. Deploy client, server and Python together. The old RMI method has been removed.

This is an experimental expression check. There are only 81 possible action sequences. Frames are sampled independently and the camera source is unauthenticated. Edited sequences, replay and real-time synthesis remain possible. Keep the workstation controlled and require a separate factor. Before enabling physical access, measure genuine rejection and attack acceptance with consenting participants, different lighting, glasses, printed photos and screen replays. Test accessibility and provide a supervised alternative. Run pilots away from production locks.

## 얼굴 등록 관리자 권한

관리자가 지정한 개인별 OS 계정만 전용 그룹 `fracs-enrollers`에 추가합니다. 공용 키오스크 계정과 인증 서버 계정에는 등록 권한을 부여하지 않습니다. 사번 입력은 등록 대상 지정에만 사용합니다. 등록 담당자는 신분증과 인사 명부로 본인과 사번을 별도 확인합니다.

- macOS에서는 시스템 설정의 사용자 및 그룹에서 전용 그룹을 생성하고 승인된 계정을 추가합니다. Linux에서는 시스템 그룹 관리 도구로 같은 이름의 그룹을 구성합니다.
- Windows에서는 로컬 보안 그룹 `fracs-enrollers`를 생성하고 등록 도구의 Python 환경에 `python -m pip install pywin32`를 실행합니다.
- 그룹 변경 후 해당 사용자의 세션을 종료하고 다시 로그인합니다. 특히 권한 회수 시 기존 프로세스와 로그인 세션을 종료합니다. `python fracs/enrollment_access.py`로 계정의 권한을 확인합니다. 그룹이 없거나 확인할 수 없으면 등록, 키 초기화, JPG 이전과 원본 삭제가 차단됩니다. 기존 사진으로 인증하는 서버는 이 그룹에 가입할 필요가 없습니다.
- `python fracs/save_face.py <사번>` 실행 전 [등록 DB 업그레이드와 권한](DB/face_registry.md)을 적용합니다. 재직자 조회 후 45초 안에 한 명만 정면에서 안내에 맞게 무표정, 눈 감기, 입 벌리기, 미소를 따라 합니다. 표정이 맞으면 자동 촬영하며 Q 또는 Esc로 취소합니다. 눈을 감는 동작은 잠시 감았다가 다시 뜹니다. 얼굴 전체가 화면 안에 들어오도록 거리를 조절합니다.
- OS 계정 자체가 인증 수단입니다. 그룹 검사만으로 파일을 직접 변경하는 행위를 막을 수는 없습니다. 배포 코드와 상위 폴더는 시스템 관리자만 수정하도록 보호합니다. 일반 사용자의 파일 변경을 차단하고 서버 계정에는 등록 자료 조회 및 퇴사 파일 삭제에 필요한 권한만 부여합니다. POSIX에서 새 파일은 소유자 전용이므로 분리된 서버에서는 배포 시 서비스 계정 전용 읽기 사본과 별도 키를 준비합니다. 키 내용은 등록 환경과 같아야 합니다. 일반 사용자는 키와 등록 폴더에 접근할 수 없도록 설정합니다.

## 지점 통합 등록 및 승인 이력

[설치 및 운영 절차](DB/face_registry.md)를 먼저 적용합니다. 신규 등록은 [상호 TLS 중앙 등록 API](DB/registration_api.md)를 사용합니다. 등록 단말에서 중앙 DB 설정과 중앙 키를 제거하세요. JPG 이전은 중앙 유지보수 환경에서 수행합니다. 일반 얼굴 인증은 기존에 배포된 로컬 파일을 계속 사용합니다.

관리자 화면에서 사원을 선택하고 **예외 승인 이력**을 누르면 해당 사번이 신규 등록자 또는 비교 후보였던 최근 100건을 확인할 수 있습니다. 퇴사자도 조회 가능합니다. 이력은 조회 전용이며 사진을 표시하지 않습니다.

## 동일인 중복 등록 검토

등록 담당자는 프로젝트 루트에서 기존 명령 `python fracs/save_face.py <사번>`을 사용합니다. 검토용 Swing 창은 PATH에 소스 실행이 가능한 JDK 11 이상이 필요합니다. 일반 인증 과정에서는 다른 사원의 사진을 불러오지 않습니다.

1. 9장 모두 표정·품질·동일인 검사를 통과하면 카메라가 닫힙니다. 담당자가 첫 무표정 사진을 사원증, 인사 정보, 현장 본인과 대조하고 가림·선명도를 확인합니다. 두 확인란을 선택하고 120초 안에 진행하세요. 취소하거나 창을 닫으면 저장되지 않습니다. 암호화 저장 직전에 해당 폴더와 중앙 등록 목록의 SFace 특징을 메모리에서 비교합니다.
2. 동일 사번(대소문자 차이 포함)은 거부합니다. 다른 사번의 최대 코사인 유사도가 0.40 미만이면 저장합니다. 점수는 확률이 아닙니다.
3. 0.40 이상 0.50 미만은 **검토**입니다. 신규·기존 사진을 보면서 사번, 신분증, 명부를 대조합니다. 서로 다른 사람이 확실할 때만 확인란을 선택하고 다음 후보 또는 등록 버튼을 누릅니다. 기본 동작은 보류입니다.
4. 0.50 이상이면 최상위 후보를 표시하고 **저장을 차단**합니다. 잘못된 차단은 담당자가 신원과 기존 등록을 확인한 후 새 사진으로 재시도합니다. 기존 사진은 변경하지 않습니다.
5. 보류, Esc, 닫기, 후보당 120초 초과, 손상된 파일, 권한 해제, 검토 중 자료 변경 시 신규 사진을 저장하지 않습니다. 확정된 예외 승인만 중앙 이력에 남깁니다. 보류·취소는 승인 이력에 포함하지 않습니다. 검토 화면은 등록 담당자만 볼 수 있는 곳에서 사용하세요.

기존 자료 점검은 `python fracs/duplicates.py`로 실행합니다. 중앙 등록 목록에서 의심되는 지점·사번 쌍과 유사도를 관리자 터미널에 표시하며 파일을 수정하지 않습니다. 출력을 일반 로그에 보관하지 마세요. JPG 이전은 의심 후보가 있으면 중단합니다. 검증 후 JPG 원본까지 정리해야 신규 등록이 가능합니다.

한 폴더의 동시 등록은 OS 파일 잠금으로 거부합니다. 지점 간에는 중앙 DB에서 등록 직전 목록을 재확인하며 변경이 있으면 검사를 다시 시작해야 합니다. 신규 등록은 기존 인원수에 비례하고 전체 쌍 점검은 인원수의 제곱에 비례합니다. 기준은 시험용이며 사내 자료로 다시 평가하세요.

## 등록 사진 암호화 및 키 관리

등록 도구는 JPEG를 메모리에서 AES-256-GCM으로 암호화한 뒤 `fracs/dataset/<사번>.face`에 저장합니다. 인증 시 파일 버전과 사번을 함께 검증합니다. 파일명에 사번이 남습니다. 키 누락, 파일 변조 또는 복호화 실패 시 인증을 중단합니다. 운영 인증은 JPG를 읽지 않습니다.

- 새 설치에서만 `python fracs/face_store.py init-key`를 한 번 실행합니다. 기본 키는 사용자 홈의 `.fracs/enrollment.key`입니다. 기존 키를 덮어쓰지 않습니다. `python fracs/face_store.py check-key`는 키의 접근 가능 여부와 길이를 확인합니다.
- 등록 도구와 서버가 같은 키를 읽도록 설정합니다. 다른 계정에서는 `FACE_KEY_FILE`로 프로젝트 밖의 절대 경로를 지정합니다. 키는 32바이트 원본입니다. POSIX에서는 소유자 전용 권한을 사용하고 Windows에서는 별도 ACL로 제한합니다. 운영 시 비밀 관리 서비스에서 키를 읽기 전용 파일로 제공하고 데이터와 분리하여 안전하게 백업합니다. 분실 시 원래 키를 복원하거나 재등록해야 합니다.
- 이전 시 등록과 인증을 잠시 중지하고 보호된 백업을 준비합니다. `python fracs/face_store.py migrate`는 기존 소문자 `.jpg`를 암호화하고 복호화 결과를 원본과 비교합니다. 처음에는 원본을 유지합니다. 확인 후 `python fracs/face_store.py migrate --remove-originals`를 실행하면 일치가 확인된 원본만 파일별로 삭제합니다. 중단 시 재실행할 수 있습니다. 기존 백업과 스냅샷은 별도 관리합니다.
- 검증 도구에서도 등록 파일명을 유지한 채 `ROOT/enrolled/`에 암호화 파일을 사용할 수 있습니다. 오프라인 검증용 평문 입력 및 별도 촬영 자료는 자동으로 암호화되지 않습니다.

## 공개 데이터 비교 결과

[Olivetti Research Laboratory, Cambridge의 ORL 데이터](https://www.cl.cam.ac.uk/Research/DTG/attarchive/pub/data/att_faces.zip)로 단일 사진 비교를 수행했습니다. OpenCV 5.1.0에서 각 사람의 1번 사진은 200×200 JPEG 등록용, 2~10번은 원본 크기 JPEG 검증용으로 고정했습니다. 검출 실패도 거부에 포함합니다. 40명 모두 등록됐습니다.

| 방식 | 본인 통과 / 360 | 타인 통과 / 14,040 | 검출 실패 |
|---|---:|---:|---:|
| 기존 Haar + 픽셀 비교 > 0.75 | 1 | 0 | 131 |
| 기존 픽셀 비교만 적용 > 0.75 | 160 | 40 | 0 |
| YuNet + SFace > 0.50 (기존) | 353 | 0 | 0 |
| YuNet + SFace > 0.50 (좌우 반전 특징 결합) | 355 | 0 | 0 |

[추가 검증 결과와 배포 조건](verification/README.md)에서 안경, 조명, 재생 및 처리 시간을 확인할 수 있습니다.

재현 명령은 `python fracs/benchmark_orl.py output/att_faces.zip`입니다. 원본 ZIP SHA-256은 `509d763bd2276aa054d260d7f1000e8be212738134f2f83d8ff13bc2adf1c8ec`입니다. 기존 검출기는 얼굴 중심으로 잘린 92×112 흑백 사진을 다시 잘라 비교하므로 실제 웹캠과 차이가 큽니다. 검출을 생략한 행은 참고용입니다. 동일인의 사진을 반복 사용한 비교이며, 0건은 오수락 위험이 없다는 의미가 아닙니다. 실제 직원, 표정 9장 전체 통과율, 위조 탐지 성능은 별도 측정해야 합니다.

## 사원 얼굴 비교 정확도 검증

승인된 로컬 검증 자료에 임시 코드를 부여하고 실제 촬영자의 신원을 별도로 확인합니다. 한 사람당 하나의 코드만 사용합니다. Git에서 제외된 별도 폴더 또는 접근이 제한된 외부 저장소를 사용합니다. 등록 때와 다른 시간에 촬영한 자료를 사용하고 등록 사진의 복사본, 변형본, 같은 영상의 인접 프레임을 독립 시도로 세지 않습니다.

- `ROOT/enrolled/A01.face` 또는 별도 시험용 `ROOT/enrolled/A01.jpg`에 등록용 얼굴 영역 사진을 둡니다. 최소 두 명이 필요합니다.
- 단일 비교는 `ROOT/probes/A01/001.jpg`처럼 원본 웹캠 프레임을 넣고 `python fracs/evaluate_faces.py ROOT`를 실행합니다.
- 9장 검증은 별도 ROOT에서 `ROOT/probes/A01/001_NENMNSNEN/1.jpg`부터 `9.jpg`까지 실제 요청 순서대로 넣고 `python fracs/evaluate_faces.py ROOT --live`를 실행합니다. 폴더명 끝에 사전에 지정한 동작 순서를 적습니다. N은 무표정, E는 양눈 감기, M은 입 벌리기, S는 미소입니다. 클라이언트와 같이 긴 변 720픽셀 이하, 합계 5 MiB 이내로 준비합니다. 운영 앱은 사진을 보관하지 않습니다.
- FRR은 본인 시도 중 거부된 비율, FAR은 각 시도를 다른 모든 등록자와 대조한 결과 중 통과한 비율입니다. 0~1 사이 값으로 표시합니다. 얼굴 검출이나 동작 검사 단계에서 실패한 시도도 분모에 포함하며 failed_before_comparison에 별도로 집계합니다. 온라인 토큰 만료, 통신 장애, 위조 공격 성공률은 측정하지 않습니다.
- 촬영 횟수를 사원별로 균형 있게 맞추고 조명, 안경, 촬영 거리별로 반복합니다. 같은 사람의 비교 결과는 서로 연관되므로 오수락 0건만으로 안전을 판단하지 않습니다. 기준값을 조정할 때는 최종 평가 자료를 분리합니다.

### 자동 백업과 장애 복구
[운영 절차](DB/backup.md)에 따라 중앙 MySQL 호스트에서 암호화 백업과 macOS 예약 작업을 구성합니다. 복구는 별도 DB에서 실행되며 출입·등록 권한은 재검토 후 활성화합니다.

### 중앙 등록 API 자동 실행 및 감시

[macOS 운영 가이드](DB/api_operations.md)에서 부팅 시 자동 시작, 자동 재시작, DB·AI 점검, 인증서 만료 경고, 관리자 알림과 GUI 상태 조회 설정을 확인할 수 있습니다.
