# Employee Face Access Prototype

A Java Swing client captures a webcam image and submits it with an employee ID to a Java RMI service. The server checks the employee in MySQL, runs the Python face matcher on the submitted image, and writes the verification result to MySQL before returning it to the client.

Use this repository for local demonstrations with synthetic or consented test data. The matcher compares resized pixel values using cosine similarity and has no liveness detection. It is unsuitable as the sole control for physical access.

## Project layout

| Path | Purpose |
| --- | --- |
| `src/client/ClientMain.java` | Webcam capture and authentication dialog |
| `src/client/RmiClient.java` | File-based authentication client |
| `src/server/ServerMain.java` | RMI registry and service startup |
| `src/server/AuthServiceImpl.java` | Employee lookup, subprocess execution, and access logging |
| `src/launcher/SystemLauncher.java` | Starts the server and Swing client in one JVM |
| `src/util/DBTest.java` | Database connection and employee lookup check |
| `fracs/` | Python matcher, Haar cascade, and optional webcam scripts |
| `DB/employee_access_db.sql` | MySQL schema and sample employee records |

## System architecture

```mermaid
flowchart TD
    subgraph CLIENT["클라이언트 (Java)"]
        CM["ClientMain\n웹캠 캡처 · Swing UI"]
        RC["RmiClient\n파일 기반 클라이언트"]
        SL["SystemLauncher\n통합 기동"]
    end

    subgraph RMI["RMI · localhost:1099"]
        IF["«interface» AuthService\nauthenticateFace(employeeId, imageBytes)"]
    end

    subgraph SERVER["서버 · AuthServiceImpl"]
        V["① 입력 검증\nID 형식 · 이미지 크기 ≤ 5 MiB"]
        SEM["② Semaphore\n동시 최대 4건 · 2초 대기"]
        FIND["③ findEmployee()\nPreparedStatement"]
        MATCH["④ matchFace()\n임시 파일 → 서브프로세스"]
        REC["⑤ recordAccess()\nPreparedStatement"]
    end

    subgraph PY["Python · auth_face.py"]
        PIPE["Haar Cascade 얼굴 감지\nGrayscale + HistEq 벡터화\nCosine Similarity > 0.75"]
        DS[("fracs/dataset/{emp_id}.jpg\n레퍼런스 이미지")]
    end

    subgraph DB["MySQL · employee_access_db"]
        EI[("employinfo\nemp_id · name · department")]
        AL[("accesslog\nemp_id · result · timestamp")]
    end

    CM -- "byte[] JPEG + 직원 ID" --> IF
    RC -- "byte[] JPEG + 직원 ID" --> IF
    SL -. 기동 .-> CM

    IF --> V --> SEM --> FIND
    FIND -- "SELECT emp_id" --> EI
    FIND --> MATCH
    MATCH -- "python auth_face.py 임시파일 emp_id" --> PIPE
    DS -- "레퍼런스 로드" --> PIPE
    PIPE -- "exit 0=일치 / exit 3=불일치 / exit 2=오류" --> MATCH
    MATCH --> REC
    REC -- "INSERT success / fail" --> AL
    REC -- "boolean 반환" --> IF
    IF -- "인증 성공·실패" --> CM
```

**인증 흐름 요약**

1. 클라이언트가 웹캠 이미지(JPEG byte[])와 직원 ID를 RMI로 전송
2. 서버가 입력을 검증하고 세마포어로 동시 처리 수를 제한
3. `employinfo` 테이블에서 직원 존재 여부 확인
4. 임시 이미지 파일을 생성하고 Python 서브프로세스 실행
5. `auth_face.py`가 Haar Cascade로 얼굴 영역을 추출하고, Grayscale + 히스토그램 평탄화 후 코사인 유사도 비교
6. 결과(성공/실패)를 `accesslog` 테이블에 기록하고 클라이언트에 반환

## Local setup

1. Install JDK 21, Eclipse, MySQL 8, Python, and the OpenCV Java bindings. Import the repository as an existing Eclipse project. Replace the machine-specific JAR entries in **Project Properties → Java Build Path** with local copies of MySQL Connector/J 9.3.0 and OpenCV 4.10.0. Configure the Swing client's VM arguments with `-Djava.library.path=<OpenCV native library directory>`. Use matching OpenCV Java and native builds for your OS and architecture.
2. Import the dump into a disposable database. The dump drops and recreates its tables and includes sample employee data.

   ```sh
   mysql -u root -p -e "CREATE DATABASE IF NOT EXISTS employee_access_db"
   mysql -u root -p employee_access_db < DB/employee_access_db.sql
   ```

3. Give the application account `SELECT` on `employinfo` and `INSERT` on `accesslog`. Configure these environment variables in the Eclipse launch configuration for the server or combined launcher. Use the same DB variables for `util.DBTest`.

   | Variable | Value |
   | --- | --- |
   | `EMPLOYEE_DB_PASSWORD` | Required local database password |
   | `EMPLOYEE_DB_USER` | Defaults to `project_user` |
   | `EMPLOYEE_DB_URL` | Defaults to MySQL on `localhost:3306/employee_access_db` with 5-second connect and socket timeouts |
   | `FACE_PYTHON` | Path to the Python executable used by the server. Defaults to `python` on `PATH`. |

4. Create a Python environment and install the matcher dependencies. Set `FACE_PYTHON` to the full path of that environment's interpreter.

   ```sh
   python -m venv .venv
   # Windows PowerShell
   .\.venv\Scripts\python.exe -m pip install opencv-python numpy scikit-learn
   # macOS or Linux
   ./.venv/bin/python -m pip install opencv-python numpy scikit-learn
   ```

5. Create `fracs/dataset/` locally and place a cropped test portrait at `fracs/dataset/<employee_id>.jpg`. Use the exact ID stored in `employinfo`. IDs can contain up to 20 ASCII letters, digits, underscores, and hyphens. Reference images and generated captures are excluded from Git. The standalone `fracs/face_test.py` script previews webcam detection and exits when you press `q`.

## Run the demo

1. Set the working directory to the repository root and run `server.ServerMain` in Eclipse. Wait for `Server is ready`. The clients look up `AuthService` on `localhost:1099`.
2. Run `client.ClientMain` and enter the test employee's ID. For a file-based smoke test, run `client.RmiClient` with the employee ID and image path as program arguments. Alternatively, run `launcher.SystemLauncher` to start the server and Swing client together.
3. Check `accesslog` after submitting a test image. Successful matches and rejections for registered employees are recorded as `success` and `fail`. The database supplies the timestamp. Unknown IDs return a rejection without an employee log row. Infrastructure and audit-write failures appear as errors in the client.

The webcam client encodes JPEGs in memory. The server accepts images up to 5 MiB, runs up to four requests concurrently, and gives each matcher process 15 seconds to finish. Each request uses its own temporary image, which the server deletes after processing. The Python command `python fracs/auth_face.py <image_path> <employee_id>` exits with status `0` for a match, `3` for a rejection, and `2` for a handled invocation or matcher error.
