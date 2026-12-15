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
        RC["RmiClient\nFile-based client"]
        SL["SystemLauncher\nCombined startup"]
    end

    subgraph RMI["RMI · localhost:1099"]
        IF["«interface» AuthService\nauthenticateFace(employeeId, imageBytes)"]
    end

    subgraph SERVER["Server · AuthServiceImpl"]
        V["① Input validation\nID format · JPEG ≤ 5 MiB · dimensions ≤ 4096 × 4096"]
        SEM["② Semaphore\nmax 4 concurrent · 2s timeout"]
        FIND["③ findEmployee()\nPreparedStatement"]
        MATCH["④ matchFace()\nstdin → subprocess"]
        REC["⑤ recordAccess()\nPreparedStatement"]
    end

    subgraph PY["Python · auth_face.py"]
        PIPE["Haar Cascade face detection\nGrayscale + mean-centered histogram-equalized pixels\nCosine Similarity > 0.75"]
        DS[("fracs/dataset/{emp_id}.jpg\nreference image")]
    end

    subgraph DB["MySQL · employee_access_db"]
        EI[("employinfo\nemp_id · name · department")]
        AL[("accesslog\nemp_id · result · timestamp")]
    end

    CM -- "byte[] JPEG + employee ID" --> IF
    RC -- "byte[] JPEG + employee ID" --> IF
    SL -. starts .-> CM

    IF --> V --> SEM --> FIND
    FIND -- "SELECT emp_id" --> EI
    FIND --> MATCH
    MATCH -- "python auth_face.py - emp_id" --> PIPE
    DS -- "load reference" --> PIPE
    PIPE -- "exit 0=match / exit 3=no match / exit 2=error" --> MATCH
    MATCH --> REC
    REC -- "INSERT success / fail" --> AL
    REC -- "boolean" --> IF
    IF -- "auth result" --> CM
```

**Authentication flow**

1. Client captures a webcam frame (JPEG byte[]) and sends it with the employee ID over RMI
2. Server validates the input format and size, then acquires a semaphore slot (max 4 concurrent)
3. `employinfo` table is queried to confirm the employee exists
4. The server streams the JPEG to `auth_face.py` through stdin
5. The script detects the face region via Haar Cascade, vectorises it with Grayscale + histogram equalisation, and compares it to the stored reference using cosine similarity
6. The result is written to `accesslog` and returned to the client as a boolean

## Local setup

1. Install JDK 21, Eclipse, MySQL 8, Python, and the OpenCV Java bindings. Import the repository as an existing Eclipse project. Put `mysql-connector-j-9.3.0.jar`, `HikariCP-6.3.0.jar`, `slf4j-api-2.0.17.jar`, and `slf4j-jdk14-2.0.17.jar` in the project’s `lib/` directory. In **Project Properties → Java Build Path**, point the OpenCV entry to your local OpenCV 4.10.0 JAR. Set `-Djava.library.path=<OpenCV native library directory>` in the Swing client's VM arguments. Match the OpenCV JAR and native library to your OS and architecture.
2. Initialize the schema and add a synthetic test employee. The bootstrap creates missing tables and preserves existing rows.

   ```sh
   mysql -u root -p -e "CREATE DATABASE IF NOT EXISTS employee_access_db"
   mysql -u root -p employee_access_db < DB/employee_access_db.sql
   mysql -u root -p employee_access_db -e "INSERT INTO employinfo (emp_id, name) VALUES ('demo01', 'Demo User')"
   ```

3. Give the application account `SELECT` on `employinfo` and `INSERT` on `accesslog`. Configure these environment variables in the Eclipse launch configuration for the server or combined launcher. Use the same DB variables for `util.DBTest`.

   | Variable | Value |
   | --- | --- |
   | `EMPLOYEE_DB_PASSWORD` | Required local database password |
   | `EMPLOYEE_DB_USER` | Defaults to `project_user` |
   | `EMPLOYEE_DB_URL` | Defaults to `jdbc:mysql://localhost:3306/employee_access_db`. JDBC connect and socket timeouts default to 5 seconds. |
   | `FACE_PYTHON` | Path to the Python executable used by the server. Defaults to `python` on `PATH`. |

4. Create a Python environment and install the matcher dependencies. Set `FACE_PYTHON` to the full path of that environment's interpreter.

   ```sh
   python -m venv .venv
   # Windows PowerShell
   .\.venv\Scripts\python.exe -m pip install opencv-python numpy
   # macOS or Linux
   ./.venv/bin/python -m pip install opencv-python numpy
   ```

5. Restrict dataset writes to enrollment administrators and give the matcher read-only access. Existing files are never overwritten by the enrollment tool. For re-enrollment, verify identity independently, suspend access and have an administrator retire the previous reference first. Use a filesystem supporting hard links.
   Run `python fracs/save_face.py <employee_id>` to enroll from a webcam, or place a cropped test portrait at `fracs/dataset/<employee_id>.jpg`. Use the exact ID stored in `employinfo`. IDs can contain up to 20 ASCII letters, digits, underscores, and hyphens. Reference images and generated captures are excluded from Git. The standalone `fracs/face_test.py` script previews webcam detection and exits when you press `q`.

## Run the demo

1. Set the working directory to the repository root and run `server.ServerMain` in Eclipse. Wait for `Server is ready`. The clients look up `AuthService` locally on port 1099. The registry and service listen on IPv4 loopback (`127.0.0.1`). Client sockets allow up to three seconds to connect and 45 seconds of inactivity while reading a response. A client timeout does not cancel an operation already running on the server.
2. Run `client.ClientMain` and enter the test employee's ID. For a file-based smoke test, run `client.RmiClient` with the employee ID and image path as program arguments. Alternatively, run `launcher.SystemLauncher` to start both together. Closing the combined client also stops its RMI service. The CLI exits with status `0` for a match, `1` for a rejection, or `2` for invalid input or a service error.
3. Check `accesslog` after submitting a test image. Successful matches and rejections for registered employees are recorded as `success` and `fail`. The database supplies the timestamp. Unknown IDs return a rejection without an employee log row. Missing or unreadable enrollment images produce a service error without incrementing the employee lockout counter. Infrastructure and audit-write failures appear as errors in the client.

The webcam client encodes JPEGs in memory. The server accepts images up to 5 MiB, runs up to four requests concurrently, and gives each matcher process 15 seconds to finish. The server requires both an exact response line (True or False) and the corresponding exit code. Deploy Java and Python together. The Python command `python fracs/auth_face.py <image_path> <employee_id>` exits with status `0` for a match, `3` for a rejection, and `2` for a handled invocation or matcher error.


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

The RMI interface exposes face authentication only. Read access history through an authorized MySQL account. Requests for the same registered employee are processed one at a time, using the canonical employee ID returned by MySQL for the five-failure lockout. Five failures within any ten-minute window lock that ID for five minutes within the running server process. The service rejects non-JPEG input and JPEGs over 4096 pixels on either axis. The RMI object filter caps image arrays at 5 MiB during unmarshalling.

Run `test.AuthInputValidationTest` as a Java application with TCP port 1099 free and `EMPLOYEE_DB_PASSWORD` unset. It uses synthetic images, a local RMI instance, and a controlled clock to verify lockout expiry. It does not need MySQL, OpenCV or enrolled faces.

The matcher uses mean-centered cosine similarity to avoid matching uniform images by brightness. The 0.75 decision threshold has not been calibrated on a representative dataset. The face matcher accepts still images and provides no liveness detection. Keep RMI on a trusted workstation and use a separate authentication factor for production physical access.
