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
