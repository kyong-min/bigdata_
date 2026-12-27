# Employee Face Authentication and Access Management

This Java 21 application handles webcam authentication, face enrollment, access administration, service monitoring, and backups. It uses Swing, RMI, JDBC, and MySQL, with native OpenCV and MediaPipe libraries for camera capture and inference. Physical door control is outside the scope of this project.

## Environment

The tested platform is macOS on Apple Silicon. In Eclipse with m2e, choose **File → Import → Maven → Existing Maven Projects**, select the repository root, and use JavaSE-21. Set the working directory to the repository root. For an existing workspace, run **Maven → Update Project**. The project also builds on JDK 24 with `--release 21`. The command-line launcher uses macOS `java_home` to find JDK 21 or later.

| Path | Purpose |
|---|---|
| `src/client`, `src/server`, `src/interface_`, `src/launcher` | Webcam authentication, local RMI, account lockouts, and access logs |
| `src/face` | Model validation, face embeddings, liveness checks, encryption, and offline evaluation |
| `src/registration` | Mutual TLS API, enrollment station, review dialogs, migration, and recovery |
| `src/admin`, `src/ops` | Access management GUI, health checks, alerts, backups, and launchd configuration |
| `src/util`, `DB` | Shared validation, JDBC utilities, database schema, and operations guides |
| `tests/java`, `tests` | Java tests and scripts for isolated MySQL instances |
| `fracs` | Three model files and the encrypted enrollment dataset for each branch |

### Build with Maven

Use the included Maven Wrapper from the project root. It selects JDK 21 or later on macOS, downloads Maven 3.9.11, and checks the distribution SHA-256. The first build needs network access to Maven Central. Java dependency versions live in [pom.xml](pom.xml). Existing JARs under `lib/` are ignored by the build and launcher.

```sh
./java.sh build
```

This runs `./mvnw compile`. Maven compiles `src/` to `target/classes`, copies runtime libraries to `target/dependency/`, and writes the resolved classpath to `target/runtime.classpath`. The classpath contains absolute paths. Rebuild after moving the repository or changing dependencies. Regenerate scheduled launchd jobs created with the previous classpath before switching installations. Avoid running a clean build in a live service directory.

### Runtime platform detection

Run `./java.sh util.RuntimePlatform` after compiling, or run `java -cp target/classes util.RuntimePlatform` with JDK 21 or later. The diagnostic needs no database, camera, or native files. It reports a normalized platform such as `macos-arm64` or `windows-x64` based on the running JVM's `os.name` and `os.arch`. Under emulation, the JVM architecture determines native library compatibility.

The detector recognizes macOS, Windows, Linux, x64, x86, ARM64, and ARM32. Unrecognized values become `unknown`. The `PLATFORM_CHECK` event reports OpenCV and MediaPipe mappings separately. These flags describe known binaries. They do not check file installation or OS prerequisites.

### Native library and models

OpenCV selects the native resource bundled with OpenPnP OpenCV 4.9.0-0. MediaPipe uses the directory matching the running JVM. The [binary pins](src/util/MediaPipeBundle.java) are specific to [MediaPipe 1.4.0 wheels](https://pypi.org/project/mediapipe/1.4.0/#files). Extract the listed files from `mediapipe/tasks/c/` in the matching wheel. Only the current platform's files are needed. The binaries are excluded from Git. Keep the directories and libraries writable only by trusted deployment administrators.

| JVM platform | Wheel platform | Destination under the project root | Verification on this project |
|---|---|---|---|
| macOS ARM64 | `macosx_11_0_arm64` | `native/macos-arm64/libmediapipe.dylib` | Model inference and integration tests on Apple Silicon |
| Windows x64 | `win_amd64` | `native/windows-x64/` with `libmediapipe.dll` and `dxcompiler.dll` | Selection and hashes only |
| Windows ARM64 | `win_arm64` | `native/windows-arm64/` with both DLLs | MediaPipe files only. This OpenCV JAR lacks Windows ARM64 |
| Linux x64 | `manylinux_2_28_x86_64` | `native/linux-x64/libmediapipe.so` | Selection and hash only |
| Linux ARM64 | `manylinux_2_28_aarch64` | `native/linux-arm64/libmediapipe.so` | Selection and hash only |

Intel macOS and 32-bit JVMs have no pinned MediaPipe bundle. On Apple Silicon only, the old `lib/libmediapipe.dylib` path works when the platform directory is absent. A missing or modified file inside an existing platform directory stops loading. The loader never tries another platform. Revalidate the native ABI before changing binary pins. File selection alone does not port shell test harnesses or scheduled jobs to Windows or Linux.

Run `./java.sh face.NativeLibraries --path` to verify the selected bundle and print its absolute library path. Run `./java.sh face.Vision` to check live model loading and inference. On Windows with JDK 21 and Maven, use `mvn clean compile` and `java -cp "target/classes;target/dependency/*" face.Vision` from the project root for the native smoke test. Windows execution has not been verified.

- Place [YuNet](https://media.githubusercontent.com/media/opencv/opencv_zoo/main/models/face_detection_yunet/face_detection_yunet_2023mar.onnx), [SFace](https://media.githubusercontent.com/media/opencv/opencv_zoo/main/models/face_recognition_sface/face_recognition_sface_2021dec.onnx), and [face_landmarker.task](https://storage.googleapis.com/mediapipe-models/face_landmarker/face_landmarker/float16/1/face_landmarker.task) in `fracs/`.

- Download [MiniFASNet V2 ONNX at the pinned revision](https://huggingface.co/garciafido/minifasnet-v2-anti-spoofing-onnx/resolve/d29c87568ca9b5662da803b10f217c4db20b142b/minifasnet_v2.onnx) to `fracs/minifasnet_v2.onnx`. Model files are excluded from Git. Maven and the Java loader check the SHA-256 in [dependencies.sha256](dependencies.sha256). Include the [Apache 2.0 license](licenses/MiniFASNet-LICENSE.txt) when distributing the model.

### SHA-256 integrity checks

The [OpenCV pins](src/util/OpenCvBundle.java) cover the seven uncompressed native resources in the OpenPnP JAR. The application checks the JVM-specific resource before the first OpenCV load. The [MediaPipe pins](src/util/MediaPipeBundle.java) cover five native libraries and the two Windows DX compiler DLLs. A missing file or digest mismatch stops the check. Keep the application, pin definitions, and native files protected against unauthorized writes.

```sh
./java.sh face.NativeLibraries
./java.sh face.NativeLibraries --verify-all
```

The first command checks the current platform. Use the second on a staging machine with all five MediaPipe bundles installed. It checks all 14 pinned files without executing foreign binaries and exits nonzero on the first failure. A digest match confirms file contents only. Test actual loading and inference on each target OS separately. For upgrades, verify the upstream package independently and review the new digests and ABI before changing pins.

### Tests and packaging

```sh
./mvnw clean verify
./java.sh face.Vision
```

The test phase checks [shared runtime file hashes](dependencies.sha256) and the selected MediaPipe bundle, then runs platform detection and library selection tests and nine isolated Java checks through JUnit 5. Review the Surefire reports in `target/surefire-reports/`. Update the manifest after independently verifying any dependency or model upgrade. The application JAR in `target/` excludes dependencies, native assets, and test classes. Use `./java.sh` to launch from the repository root.

- `./mvnw test` runs the regression suite. Once the wrapper, plugins, and dependencies are cached, use `./mvnw -o clean verify` for an offline build.
- `bash tests/java.sh face.Benchmark` runs the suite followed by an optional benchmark. The public dataset is separate.
- `bash tests/registry_mysql.sh` runs the isolated MySQL, GUI, and RMI integration tests on a configured test Mac. It requires the local MySQL installation, OpenSSL, GUI access, free test ports, and test data. It runs separately from the default Maven lifecycle.

### Application entry points

Verify the database, keys, and certificates before starting a service. **Never start a test server in a production directory. Startup triggers automatic deletion of former employees’ face files.**

```sh
./java.sh server.ServerMain --check
./java.sh launcher.SystemLauncher
./java.sh admin.AccessAdmin
./java.sh registration.RegistrationServer
./java.sh registration.Enroll EMP001
./java.sh ops.Monitor gui
```

Run the enrollment service and station under separate accounts in separate environments. See [Enrollment API setup](DB/registration_api.md), [Service monitoring](DB/api_operations.md), and [Backup and recovery](DB/backup.md). Recreate legacy scheduled jobs with the Java entry points during migration.

### Database setup

1. Initialize the schema and add a synthetic test employee. The bootstrap creates missing tables and preserves existing rows.

   ```sh
   mysql -u root -p -e "CREATE DATABASE IF NOT EXISTS employee_access_db"
   mysql -u root -p employee_access_db < DB/employee_access_db.sql
   mysql -u root -p employee_access_db -e "INSERT INTO employinfo (emp_id, name) VALUES ('demo01', 'Demo User')"
   ```

2. Give the application account `SELECT` on `employinfo` and `employee_access` and `INSERT` on `accesslog`, plus `SELECT, INSERT, UPDATE` on `auth_lockout`. Configure these environment variables in the Eclipse launch configuration for the server or combined launcher. Use the same DB variables for `util.DBTest`.

   | Variable | Value |
   | --- | --- |
   | `EMPLOYEE_DB_PASSWORD` | Service password when no file or prompt is used |
   | `EMPLOYEE_DB_PASSWORD_FILE` | Absolute path to a UTF-8 password file outside the repository. On POSIX, restrict access to the owner (0600 or 0400). |
   | `EMPLOYEE_DB_USER` | Defaults to `project_user` |
   | `EMPLOYEE_DB_URL` | Defaults to `jdbc:mysql://localhost:3306/employee_access_db`. JDBC connect and socket timeouts default to 5 seconds. |
   | `EMPLOYEE_DB_CA` | Absolute path to a PEM file of trusted MySQL CA certificates. Required for remote employee and administrator connections. |

### Windows private file permissions

The [private file policy](src/util/PrivateFiles.java) checks Windows access control lists (ACLs) for secrets, encrypted enrollment files, private data directories, and backups. New private files and directories use a protected DACL for the running account's SID. Directories pass the private rule to child files and directories. Explicit access for other principals, including groups, missing ACLs, wrong owners, and reparse points cause rejection. Use a local NTFS volume and a separate private directory for each service account. Keep parent directories under trusted control. A Windows administrator may still take ownership.

Use JDK 21+ and Maven on Windows. Run these PowerShell commands as the account that will use the directory. The check reports an error on existing unsafe paths without changing their permissions. Provision secrets into the private directory without copying an old file's ACL, then validate each file.

```powershell
mvn.cmd clean compile
$private = Join-Path $env:LOCALAPPDATA 'FRACS-Private'
$cp = 'target/classes;target/dependency/*'
java.exe -cp $cp util.PrivateFiles --init-dir $private
java.exe -cp $cp util.PrivateFiles --check $private
```

Run `./tests/windows-acl.ps1` in PowerShell for an isolated NTFS check. The script creates a disposable directory and synthetic file, verifies protected inheritance, and expects rejection after granting Everyone read access. It needs no MySQL instance or AI models. This check is separate from the full Windows application port. The existing POSIX policy uses 0600 for new private files and 0700 for new directories.

### MySQL transport security

The authentication server, admin GUI, and enrollment registry share [one JDBC policy](src/util/MySqlTls.java). All TCP connections require TLS 1.2 or 1.3. For remote hosts the driver uses `VERIFY_IDENTITY` with the specified CA bundle and verifies the server name. Choose a DNS name or IPv4 address listed in the certificate SAN. The registry reads `FACE_REGISTRY_CA` separately from the enrollment API's `REG_API_CA`.

For example, configure the employee service with the actual database hostname and CA path before running its preflight check.

```sh
export EMPLOYEE_DB_URL=jdbc:mysql://db.example.test:3306/employee_access_db
export EMPLOYEE_DB_CA=/etc/fracs/mysql-ca.pem
./java.sh util.DBTest
```

Only `localhost` and `127.0.0.1` can omit the CA. These connections use `REQUIRED`, which encrypts traffic without authenticating the server. Supply the CA to enable identity checks locally too. A MySQL instance with TLS disabled will fail to connect. Use a single host, optional numeric port, and a database name containing letters, digits, or underscores. JDBC URL parameters, embedded credentials, IPv6 literals, and multi-host URLs are rejected. Protect CA files from unauthorized changes and restart the application after CA rotation.

## Employment status and access permissions

Access requires both `ACTIVE` employment status and an explicit `ALLOW` decision. An unset status, `LEAVE`, `RESIGNED`, or `DENY` blocks access. The server checks eligibility before face matching and again in the transaction that records the result. A policy denial does not count as a failed match. Granting access leaves any existing lockout in effect.

### Installation and migration

Use the MySQL client with MySQL 8.0.29 or later. New installations include the policy tables in `DB/employee_access_db.sql`. For existing databases, install the lockout table first, then run `DB/upgrade_employee_access.sql`. Match the character set and collation of the existing employee ID column. Use a persistent deployment account as the procedure owner. The script preserves existing procedures with the same name.

Adapt these grants to the service account and each administrator’s individual account. Membership in the enrollment OS group grants no access policy privileges. Keep policy writes and administrative procedure execution disabled for the authentication server.

```sql
USE employee_access_db;
GRANT SELECT ON employee_access_db.employee_access TO 'project_user'@'localhost';
GRANT EXECUTE ON PROCEDURE employee_access_db.manage_employee_access TO 'access_admin'@'localhost';
GRANT SELECT (emp_id, name, department) ON employee_access_db.employinfo TO 'access_admin'@'localhost';
GRANT SELECT ON employee_access_db.employee_access TO 'access_admin'@'localhost';
GRANT SELECT ON employee_access_db.employee_access_history TO 'access_admin'@'localhost';
```

**Before switching servers**, reconcile every employee’s status and permissions with the HR roster. Arrange separate access controls during migration because the old server skips these checks. A deployment operator with employee read privileges can count missing assignments with this query.

```sql
SELECT COUNT(*) AS unassigned FROM employinfo e
LEFT JOIN employee_access p ON p.emp_id=e.emp_id WHERE p.emp_id IS NULL;
```

### Administrative commands

Use a dedicated connection with your individual database account. Each call runs in its own transaction and records the previous and new states, account, reason, and timestamp. Match the case of the employee ID exactly. Keep sensitive HR details out of the reason field.

Grant initial access to the demo employee and check the resulting history.

```sql
CALL manage_employee_access('demo01','ACTIVE','Employment verified');
CALL manage_employee_access('demo01','ALLOW','Access approved');
SELECT * FROM employee_access WHERE emp_id='demo01';
SELECT * FROM employee_access_history WHERE emp_id='demo01' ORDER BY change_id DESC;
```

| Action | Example | Effect |
|---|---|---|
| Suspend access | `CALL manage_employee_access('demo01','DENY','Access suspended');` | Preserves employment status |
| Start leave | `CALL manage_employee_access('demo01','LEAVE','Leave started');` | Revokes access |
| Return from leave | `CALL manage_employee_access('demo01','ACTIVE','Return verified');` | Requires a separate `ALLOW` call |
| Record departure | `CALL manage_employee_access('demo01','RESIGNED','Employment ended');` | Permanently blocks reactivation of this ID |

### Administrator GUI

Run `admin.AccessAdmin` as a Java Application in Eclipse. Set the same `EMPLOYEE_DB_URL` as the server and sign in with your individual MySQL account using the grants above. The GUI does not save passwords to disk. Close and reopen it to switch accounts.

1. Search by employee ID, name, or department. Click a row to select it or a column header to sort.
2. Enter a reason to enable the available actions. Grant access separately when an employee returns from leave.
3. Re-enter the employee ID to confirm departure. **This action is irreversible.** Use a new ID for a rehire. If the connection drops during an update, refresh and check the result before retrying.

### Automatic deletion of former employees’ face files

Confirm that the database and enrollment directory belong to the same environment. **Startup also deletes files for previously recorded departures.** Access ends when the departure transaction commits through either SQL or the GUI. At startup and every 30 seconds, the server looks up IDs marked as resigned with access denied and deletes their local `.face` and `.jpg` files from `fracs/dataset`. If the server is offline, cleanup resumes at the next startup. Check-only mode (`--check`) skips deletion.

Check server warnings for deletion failures. The server retries on the next cycle and skips symbolic links. Resolve any enrollment file validation errors that prevent startup before cleanup can run. The service account needs permission to delete files in the target directory. POSIX directory write access also allows file creation, so use a dedicated service account and restrict access. Always pair a temporary test database with an isolated enrollment directory.

Cleanup uses ordinary file deletion. Apply separate retention and disposal policies to backups, snapshots, evaluation data, and copies on other devices. Employee records, access logs, and change history are retained.

## Operational logs and troubleshooting

Application events use one JSON object per line on standard error. Standard output remains available for tool results, including generated launchd files and backup names. Keep the output of the privileged duplicate audit private because it contains employee IDs. JVM, native library, and third-party library diagnostics may also appear on standard error. Use the optional application log files for JSON-only ingestion.

To enable local files, create a dedicated directory outside the checkout, owned by the account running the service. Repeat for each service account. Set the variable in the service environment and regenerate launchd jobs when changing their settings.

```sh
install -d -m 700 "$HOME/.fracs/logs"
export FRACS_LOG_DIR="$HOME/.fracs/logs"
```

The application rotates `fracs-<slot>-<generation>.jsonl` at approximately 5 MB, keeping five files per writer slot. A missing or unsafe configured directory produces `LOG_FILE_UNAVAILABLE` on standard error. Without this setting, file logging is off except for the monitor's existing rotating event log. Keep log access restricted and apply the organization's retention policy.

Each event has a UTC `time`, `level`, stable `event` code, process ID (`pid`), and UUID (`trace`). INFO covers normal activity, WARN covers recoverable problems and rejected API requests, and ERROR covers failed operations. For an incident, search the server and client logs for the reference shown in the GUI or the API response header `X-Request-ID`.

```sh
grep -F -- 'paste-the-incident-uuid-here' "$FRACS_LOG_DIR"/*.jsonl
```

| Event or field | What to check |
|---|---|
| `AUTH_LOOKUP`, `AUTH_MATCH`, `AUTH_RECORD` | Eligibility lookup, matcher process, or the audit and lockout transaction. A normal rejected match is an access decision. |
| `ReferenceUnavailable`, `ReferenceDecryptionFailed` | Enrollment file and key availability, then file integrity and key selection. |
| `DB_CHECK`, `sqlState`, `dbCode` | Service credentials, grants, TLS, and schema. Check `secondary` and `suppressed` for additional cleanup failures. |
| `MODEL_CHECK` | Exit 11 indicates key access, 12 indicates model initialization, 13 indicates enrollment data, and −1 indicates a process or timeout failure. |
| `API_START_ENROLLMENT`, `API_REVIEW`, `API_COMMIT` | Check `status`, `elapsedMs`, and the matching terminal trace. Successful health polls are omitted. |
| `BACKUP`, `RESTORE` | Check the child exit code or timeout cause. `IdleTimeout` indicates stalled I/O and `OverallTimeout` indicates the total deadline. Keep an incomplete recovery database isolated. |
| `HEALTH_CHANGE`, `ALERT_DELIVERY_FAILED` | Check API, DB, model or certificate health and the alert channel. |

[Events.java](src/util/Events.java) records exception types and application locations without raw exception messages, stack dumps, SQL text, credentials, tokens, employee IDs, or image bytes. The application log is separate from MySQL access and administrator audit records. Normal user cancellation and failed biometric matches do not generate service errors.

## Startup checks

Run from the repository root. In Eclipse, use `server.ServerMain` as the main class and enter the options under **Program arguments**.

| Options | Behavior |
|---|---|
| `--check --prompt` | Prompt once for the service password, run checks, and exit |
| `--check` | Check the configured credentials and dependencies, then exit |
| `--prompt` | Prompt for the password and start the server if checks pass |
| None | Start the server if checks pass with the configured credentials |

The server tries the interactive password, password file, and environment variable in that order. An unreadable configured password file stops startup. Keep passwords out of JDBC URLs. Use `util.DBTest` for database checks only. The combined launcher, `launcher.SystemLauncher`, runs checks automatically before starting the authentication server.

- The service account checks database writability, required tables and columns, and InnoDB usage. Plain `EXPLAIN` checks SQL privileges without creating access or lockout records. A successful check cannot guarantee that a later commit will succeed.
- For MySQL error 1045, check the account, password, and connecting host. For 1142 or 1143, check grants. For 1146 or 1054, check tables and columns. Run the server with the service account.
- The Java matcher checks key access, detector loading, liveness inference, and enrollment file decryption. An empty dataset produces a warning because the key cannot be verified against existing files. Model errors, key errors, damaged enrollment files, or a 45-second timeout prevent startup.
- Check-only mode leaves ports and the webcam closed. A port conflict can still prevent the actual server from starting.

## Run the demo

1. Set the working directory to the repository root and run `server.ServerMain` in Eclipse. Wait for the `SERVER_READY` event. The clients look up `AuthService` locally on port 1099. The registry and service listen on IPv4 loopback (`127.0.0.1`). Client sockets allow up to three seconds to connect and 45 seconds of inactivity while reading a response. A client timeout does not cancel an operation already running on the server.
2. Run `client.ClientMain` or start both components with `launcher.SystemLauncher`. Enter the employee ID and press **Start capture**. Hold each expression until the beep. Standard minimum holds total 3.4 seconds (0.6 seconds for setup, 0.4 seconds for each peak and 0.3 seconds for each neutral return). Select **Slow capture** for 15.3 seconds. The four intermediate steps wait for a partial movement with no fixed hold. Camera startup, movement, frame timing and server processing add to these durations. Enable sound for the eyes-closed prompt. File arguments are rejected.
3. Check `accesslog` after completing a challenge. Successful matches and rejections for registered employees are recorded as `success` and `fail`. The database supplies the timestamp. Unknown IDs return a rejection without an employee log row. Missing or unreadable enrollment images produce a service error without incrementing the employee lockout counter. Infrastructure and audit-write failures appear as errors in the client.

### Reusable matcher JVMs

The webcam client requires the verified MediaPipe library and `fracs/face_landmarker.task` on the station. It shows a local preview, step count, remaining time and a cancel button. Each step waits for its minimum prompt duration and a current frame with one detected face, adequate size, frontal alignment, lighting, sharpness and the requested expression. If no beep sounds after three seconds with eyes closed, open your eyes and check the guidance. The 30-second client budget starts before requesting the 35-second challenge. Cancellation or expiry during capture discards the partial sequence without submitting it. Local checks are guidance only. The server independently verifies all 13 frames. The pilot quality limits come from enrollment and need validation on station cameras.

The client displays a copy of the camera pixels. During minimum holds, the client gives feedback on the raw frame without a JPEG round trip. Once eligible, each candidate is encoded and the client checks the decoded transmission image before selecting it.

The webcam client encodes JPEGs in memory. Each sequence can contain up to 5 MiB. The server starts one matcher JVM at startup and adds workers on demand, up to four. Each worker processes one request at a time. It reuses the AI models, reads the encrypted enrollment file and key again for each request, and creates a new challenge sequence. Restart the server after replacing models or native libraries.

During authentication the worker decodes and extracts landmarks for at most one upcoming frame while checking the current image. The caller evaluates motion, identity, replay and presentation attack checks in order. An early rejection drains outstanding work and releases both native buffers before reuse. Run `./mvnw test-compile` and `bash tests/anti-spoof.sh --benchmark` to compare sequential and overlapped inference on the same public sample. See [measurement details](verification/README.md).

The server checks the request identifier and result code on every reply. A timeout (15 seconds per exchange), broken connection, or invalid reply discards the worker and returns a service error. The server never retries a consumed challenge. Later requests can start replacement workers. Server shutdown stops all workers.

Run `bash tests/matcher.sh` with the ORL archive at `output/att_faces.zip`. The test uses a temporary key and isolated enrollment directory. It compares seven one-shot JVM launches with seven requests to a warm worker using the same 13 repeated frames. Both paths must reject the replay. The median measures matcher latency only. Early rejection can skip later frames, so this benchmark excludes successful full-sequence processing, camera capture, RMI, and database time.

## Persistent lockouts for existing databases

1. Before replacing the server, run `DB/upgrade_auth_lockout.sql` on the existing database as an administrator. It adds the lockout table and preserves existing rows. The new foreign key column must match the character set and collation of `employinfo.emp_id`.
2. Adjust the following grant for the service account and host before deploying the new server. Authentication stops with an error if the table or privileges are missing.

   ```sql
   GRANT SELECT, INSERT, UPDATE ON employee_access_db.auth_lockout TO 'project_user'@'localhost';
   ```

3. The upgrade cannot import the previous server’s in-memory state. If necessary, pause authentication requests for the full ten-minute failure window before the first switch. Committed state persists after migration. All servers must use the same writable database.

The database stores the four most recent failure timestamps and the lockout expiry in Unix microseconds using database time. A fifth failure within ten minutes clears the failure count and locks the ID for five minutes. Requests during a lockout leave its expiry unchanged. A successful match resets the failure history. Lockout updates and access logs commit together. Rolled-back attempts do not count.

## Database operation

The server reuses up to four JDBC connections. Lookup and audit writing each borrow a connection and return it immediately. Face matching runs without a borrowed connection. Waiting for a connection and executing a statement each have a five-second timeout. If the audit insert fails, the client receives a service error. An insert is never retried automatically because a lost response can leave the commit outcome unknown.

On an existing database initialized using the original dump, run `DB/upgrade_accesslog_index.sql` once to replace the employee-only index with `(emp_id, access_time, log_id)`. The bootstrap already creates this index for a new database. Use an authorized reader account for the following history query.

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

## Presentation attack detection

Enrollment stations, the central registration API and authentication matcher workers run MiniFASNet V2 locally using OpenCV DNN. Each worker verifies the model bytes before loading them and runs a startup inference. Missing or invalid models prevent initialization. Restart workers after replacing any asset. Projected face embeddings and legacy reference images are never evaluated as live camera input.

The model uses an unaligned 2.7× context crop around the YuNet face box, limited to the image boundaries. The [original preprocessing](https://github.com/minivision-ai/Silent-Face-Anti-Spoofing/blob/master/src/data_io/functional.py) and [class mapping](https://github.com/minivision-ai/Silent-Face-Anti-Spoofing/blob/master/test.py) take precedence over conflicting text in the [ONNX model card](https://huggingface.co/garciafido/minifasnet-v2-anti-spoofing-onnx). Input is 80×80 BGR float32 in the 0–255 range. The live score is softmax class 1.

All 13 samples must pass. Pilot minima are 0.50 for neutral frames, 0.20 for other frames and 0.80 for the sequence mean. A failed PAD check ends the attempt. No score is returned to the client. Validate these thresholds with independent bona fide users and presentation attacks on each target camera. Keep a separate access factor. The classifier cannot establish camera provenance or guarantee deepfake rejection.

On macOS, run `./mvnw test-compile` followed by `bash tests/anti-spoof.sh`. The isolated check verifies startup failures, then tests three hash-pinned upstream sample images. Missing sample images are downloaded to a temporary folder. This check does not require a database, camera or employee data.

## Active challenge limitations

The server binds a random token to the employee and four random actions (close both eyes, open mouth or smile), alternating with neutral frames. Tokens expire after 35 seconds and are consumed on submission. Each frame must match the enrolled portrait and the requested pose. Missing dependencies or a bad model cause a service error. A rejected sequence counts as one failed match. Deploy the client and server with matching models. The old RMI method has been removed.

Each of the four actions requires a partial expression, a peak and a neutral return. The nine-character token suffix stays the same. For example, `NENMNSNEN` expands to `NeENmMNsSNeEN` in capture order. Lowercase letters mark partial motion. Upgrade both ends of enrollment and authentication together. Nine-image packets are rejected. The 5 MiB authentication limit is unchanged.

The server recomputes landmarks, expression scores, identity and replay checks for every image. The active score must rise by at least 0.04 at each outward step and fall by at least 0.08 on return. Adjacent outer-eye distances must have a ratio between 0.75 and 1.33. Eye midpoint displacement is limited to 55% of the smaller distance. These are pilot limits. The partial stages have no fixed minimum hold. Wait for each beep before advancing.

This is an experimental expression check. There are only 81 possible action sequences. The server checks sampled movement. The camera source and timing between samples remain unauthenticated. Edited sequences, replay and real-time synthesis remain possible. Keep the workstation controlled and require a separate factor. Before enabling physical access, measure genuine rejection and attack acceptance with consenting participants, different lighting, glasses, printed photos and screen replays. Test accessibility and provide a supervised alternative. Run pilots away from production locks.

## Enrollment operator permissions

Add only individually approved OS accounts to the dedicated `fracs-enrollers` group. Exclude shared kiosk accounts and the authentication server account. Entering an employee ID selects the enrollment record. The operator must independently verify the person and ID against an identity document and the HR roster.

- On macOS, create the group and add approved accounts under **Users & Groups** in System Settings.
- On Windows, create a local `fracs-enrollers` group on each station and API host. Add approved users directly on stations and the enrollment service account directly on the API host. Both the enabled token group and current direct user SID membership are required. Nested groups and built-in Administrators alone grant no access. Removal takes effect at the next check. After a grant, sign in again or restart the service. Missing groups and lookup errors block enrollment. Database administration remains separate.
- On Windows with JDK 21+ and Maven, run `./tests/windows-enrollment.ps1 -Expected Allow` as an approved operator and repeat with `-Expected Deny` as an unauthorized user. The script checks existing permissions without changing memberships. After compilation, run `java.exe -cp "target/classes;target/dependency/*" registration.EnrollmentAccess` for a standalone check. Exit codes are 0 for approval, 3 for denial and 1 for a check failure.
- On Unix, after a membership change, sign out and back in. When revoking access, terminate existing processes and sessions. Verify membership with `id -Gn`. If the group is missing or membership cannot be verified, the application blocks enrollment, key initialization, JPG migration, and original file deletion. The authentication server can use existing portraits without group membership.
- Apply the [registry database upgrades and grants](DB/face_registry.md) before running `./java.sh registration.Enroll <employee-id>`. After the active employee lookup, one person must face the camera and complete the prompts within 45 seconds. Keep the entire face in frame. Follow the prompts for a neutral face, closed eyes, open mouth, and smile. For the eye action, slowly half-close both eyes, then close them fully at the first beep and reopen at the second. Capture happens automatically when the expression matches. Cancel or close the window to stop.
- The OS account identifies the operator. Group checks alone cannot prevent direct file changes. Restrict write access to deployed code and parent directories to system administrators. Give the server only the access needed to read enrollment data and delete files for former employees. New POSIX files are owner-only. For a separate server, provision a service-account-only read copy and a separate copy of the same key. Deny ordinary users access to both the key and enrollment directory.

## Multiple face templates

New central enrollments use neutral frames 1, 7 and 13 from the same challenge. The server validates all 13 frames and requires pairwise cosine similarity above 0.50 for the three templates. The encrypted SFT1 payload holds the first cropped JPEG and two extra 128-float embeddings. Only the portrait is displayed during review. No new SQL columns, side files or additional capture steps are required.

- Legacy encrypted JPEGs retain the single-reference rule (> 0.50). No existing record is silently upgraded. Collect a new approved enrollment to obtain independent samples.
- Each authentication frame needs at least two scores above 0.50 and a primary score above 0.40. This pilot rule can accept a primary score in (0.40, 0.50] when both additional templates agree. Validate it on representative employees before deployment. All 13 frames still need to pass pose, identity and replay checks.
- Duplicate screening and audits use the strongest pair across both records. Registry comparisons stream and decrypt encrypted profiles to obtain the extra vectors. Measure database traffic and latency at branch scale.
- Upgrade the API, enrollment stations, matcher and maintenance tools together before writing new records. Older readers cannot decode SFT1. Keep the pinned model and preprocessing consistent. A model change requires a compatible reader and revalidation of stored embeddings.
- Run `bash tests/java.sh face.TemplateBenchmark` for a paired public-data comparison. See [the evaluation notes](verification/README.md) for exclusions.

## Cross-branch enrollment and approval history

Follow the [registry setup and operations guide](DB/face_registry.md) first. New enrollments use the [central enrollment API with mutual TLS](DB/registration_api.md). Remove central database settings and the central encryption key from enrollment stations. Run JPG migration in the central maintenance environment. Routine authentication continues to use deployed local files.

Select an employee in the administrator GUI and open **Exception approval history** to view the latest 100 entries where the employee was the applicant or a comparison candidate. Former employees remain searchable. The history is read-only and contains no displayed photos.

## Duplicate enrollment review

From the repository root, run `./java.sh registration.Enroll <employee-id>`. The enrollment process opens the Swing review dialogs. Routine authentication never loads other employees’ portraits.

1. The camera closes once all 13 frames pass expression, quality, and identity checks. Compare the first neutral portrait with the employee badge, HR record, and person present. Check sharpness and facial visibility. Select both checkboxes and proceed within 120 seconds. Canceling or closing the window discards the enrollment. Before saving, the system compares SFace embeddings in memory against the local directory and central registry.
2. An existing employee ID is rejected even if the letter case differs. If the highest cosine similarity to another ID is below 0.40, enrollment can proceed. Similarity scores are not probabilities.
3. Scores from 0.40 up to but excluding 0.50 require **manual review**. Compare both portraits, IDs, identification documents, and roster entries. Only when the people are clearly different should you check the box and advance to the next candidate or complete enrollment. The default action is to defer.
4. At 0.50 or above, the server **blocks enrollment** and withholds candidate photos. For a suspected false match, verify the identity and existing record before retrying with a new photo. Existing portraits remain unchanged.
5. Deferring, pressing Esc, closing the window, exceeding 120 seconds per candidate, encountering damaged files, losing permissions, or detecting changes during review prevents saving. The central history records only confirmed exceptions. Keep the review screen visible only to authorized operators.

Run `./java.sh registration.Maintenance audit` to inspect existing records. It prints suspected branch and employee ID pairs with similarity scores to the administrator’s terminal without modifying files. Keep this output out of general logs. JPG migration stops on suspected duplicates. Verify the migration and remove the original JPGs before enrolling new employees.

An OS file lock prevents concurrent enrollments in one directory. Across branches, the central database rechecks the registry immediately before saving. Restart the review if records have changed. Enrollment time grows linearly with the number of records, while a full pairwise audit grows quadratically. Validate the pilot thresholds against representative employee data.

## Enrollment encryption and key management

The enrollment tool encrypts the complete enrollment record in memory with AES-256-GCM and saves it as `fracs/dataset/<employee-id>.face`. Authentication verifies the file version and employee ID. The filename exposes the ID. A missing key, tampering, or decryption failure stops authentication. Production authentication accepts no JPG enrollment files.

- On a fresh installation, run `./java.sh registration.Maintenance init-key` once. The default key path is `~/.fracs/enrollment.key`. Existing keys are preserved. Use `./java.sh registration.Maintenance check-key` to check key access and length.
- Configure the enrollment tool and authentication server to read the same local key. For separate accounts, set `FACE_KEY_FILE` to an absolute path outside the project. Use a raw 32-byte key with owner-only permissions. In production, supply a read-only file through a secrets manager and back up the key securely, separately from the data. If you lose the key, restore the original or re-enroll affected employees.
- Pause enrollment and authentication and create a protected backup before migration. Run `./java.sh registration.Maintenance migrate` to encrypt existing lowercase `.jpg` files and compare the decrypted results with the originals. This first pass retains the originals. After verification, run `./java.sh registration.Maintenance migrate --remove-originals` to delete only verified originals, one at a time. You can rerun an interrupted migration. Manage earlier backups and snapshots separately.
- Offline evaluation accepts encrypted files in `ROOT/enrolled/` with their original filenames. Plaintext evaluation inputs and separately captured samples remain unencrypted unless you protect them separately.

## Public dataset results

The original single-image benchmark used the [ORL dataset from Olivetti Research Laboratory, Cambridge](https://www.cl.cam.ac.uk/Research/DTG/attarchive/pub/data/att_faces.zip) with OpenCV 5.1.0. For each person, image 1 served as a 200 × 200 JPEG enrollment portrait and images 2–10 as original-size JPEG probes. Detection failures counted as rejections. All 40 participants enrolled successfully.

| Method | Genuine accepts / 360 | Impostor accepts / 14,040 | Detection failures |
|---|---:|---:|---:|
| Legacy Haar + pixel comparison > 0.75 | 1 | 0 | 131 |
| Legacy pixel comparison alone > 0.75 | 160 | 40 | 0 |
| Original YuNet + SFace > 0.50 | 353 | 0 | 0 |
| YuNet + SFace with original and mirrored embeddings > 0.50 | 355 | 0 | 0 |

See [additional evaluation results and deployment criteria](verification/README.md) for eyewear, lighting, replay tests, and processing times.

Run `bash tests/java.sh face.Benchmark` to benchmark the Java implementation. The Haar and pixel results are historical. The original ZIP’s SHA-256 is `509d763bd2276aa054d260d7f1000e8be212738134f2f83d8ff13bc2adf1c8ec`.

The legacy detector cropped already face-centered 92 × 112 grayscale images again, which differs substantially from webcam capture. The row without detection is for reference only. The comparisons reuse images of the same people. Zero observed false accepts does not establish zero risk. Measure employee accuracy, complete 13-frame success rates, and spoof resistance separately.

## Automated authentication baseline

Prepare the [public fixtures](verification/README.md) and FFmpeg, then run `bash tests/auth-evaluation.sh` on macOS. The runner verifies the three fixture hashes, runs the Java matcher components offline and compares aggregate counts against [the reviewed baseline](verification/motion-baseline.json). Check the exit status before using `target/auth-evaluation.json`. A failed setup may leave a previous report in place. The runner never updates the reviewed baseline. No employee images, credentials or database access are needed.

The check fails on incompatible protocols, thresholds, input hashes or trial counts, additional missing ORL probes, or any increase in false accepts, false rejects or replay passes per condition. EER and timing are descriptive. Run `./mvnw test` for the metric and regression logic without public datasets.

## Evaluating accuracy with employee data

Assign one temporary code per participant in an approved local dataset. Independently verify each participant’s identity. Store samples outside Git in an excluded directory or on restricted external storage. Capture probes in a separate session from enrollment. Copies, transformations, and adjacent frames from the same video do not qualify as independent attempts.

- **Enrollment.** Provide cropped portraits for at least two people using paths such as `ROOT/enrolled/A01.face` or a test-only `ROOT/enrolled/A01.jpg`.
- **Single images.** Place original webcam frames under paths such as `ROOT/probes/A01/001.jpg` and run `./java.sh face.Evaluate ROOT`.
- **Thirteen-frame sequences.** Use a separate root. Place `1.jpg` through `13.jpg` in `ROOT/probes/A01/001_NENMNSNEN/` in the requested order and run `./java.sh face.Evaluate ROOT --live`. Encode the prescribed sequence in the directory suffix. N means neutral, E means both eyes closed, M means mouth open, and S means smile. Match the client limits of 720 pixels on the longest side and 5 MiB total. The production client does not retain authentication photos.
- **Metrics.** The false rejection rate (FRR) is the fraction of genuine attempts rejected. The false acceptance rate (FAR) is the fraction of successful comparisons against all other enrolled identities. Both range from 0 to 1. Denominators include detection and action failures. Only single-image mode reports these separately in `failed_before_comparison`. Offline evaluation excludes online token expiry, network failures, and attack success rates.
- **Study design.** Balance attempts per employee and repeat tests across lighting conditions, eyewear, and camera distances. Comparisons involving the same person are correlated. Avoid drawing safety conclusions from zero false accepts alone. Reserve a separate final evaluation set when tuning thresholds.

## Automated backups and disaster recovery

Follow the [backup and recovery guide](DB/backup.md) to configure encrypted backups and scheduled macOS jobs on the central MySQL host. Restore into a separate database. Review access and enrollment permissions before reactivating them.

## Central enrollment API startup and monitoring

The [macOS operations guide](DB/api_operations.md) covers startup at boot, automatic restart, database and AI health checks, certificate expiry warnings, administrator notifications, and the GUI status view.
