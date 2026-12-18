# Only sourced by registry_mysql.sh. Use a separate schema and temporary working directory.
(
set -eu
export POLICY_TEST_PASSWORD=$(openssl rand -hex 24)
export EMPLOYEE_DB_USER=auth_test EMPLOYEE_DB_PASSWORD=$(openssl rand -hex 24)
export EMPLOYEE_DB_URL="jdbc:mysql://127.0.0.1:$port/auth_lockout_test"
unset EMPLOYEE_DB_PASSWORD_FILE REG_STATUS_TOKEN_FILE
MYSQL_PWD="$ROOT_TEST_PWD" "$bin/mysql" --no-defaults -uroot -S "$tmp/mysql.sock" <<SQL
CREATE DATABASE auth_lockout_test;
USE auth_lockout_test;
source DB/employee_access_db.sql
INSERT INTO employinfo(emp_id,name) VALUES ('demo01','1'),('demo02','2'),('demo03','3'),('rollback','4'),('policy01','policy'),('gui01','GUI'),('F','API');
INSERT INTO employee_access SELECT emp_id,'ACTIVE',1 FROM employinfo WHERE emp_id NOT IN ('policy01','gui01');
ALTER TABLE accesslog ADD CONSTRAINT fail_rollback CHECK (emp_id <> 'rollback');
CREATE USER 'auth_test'@'127.0.0.1' IDENTIFIED BY '$EMPLOYEE_DB_PASSWORD';
CREATE USER 'policy_test'@'127.0.0.1' IDENTIFIED BY '$POLICY_TEST_PASSWORD';
GRANT SELECT ON auth_lockout_test.employinfo TO 'auth_test'@'127.0.0.1','policy_test'@'127.0.0.1';
GRANT SELECT ON auth_lockout_test.employee_access TO 'auth_test'@'127.0.0.1','policy_test'@'127.0.0.1';
GRANT INSERT ON auth_lockout_test.accesslog TO 'auth_test'@'127.0.0.1';
GRANT SELECT, INSERT, UPDATE ON auth_lockout_test.auth_lockout TO 'auth_test'@'127.0.0.1';
GRANT SELECT ON auth_lockout_test.employee_access_history TO 'policy_test'@'127.0.0.1';
GRANT EXECUTE ON PROCEDURE auth_lockout_test.manage_employee_access TO 'policy_test'@'127.0.0.1';
SQL
export FACE_KEY_FILE="$tmp/local"
mkdir "$tmp/station/lib"
cp lib/libmediapipe.dylib "$tmp/station/lib/"
cp fracs/*.onnx fracs/face_landmarker.task "$tmp/station/fracs/"
cd "$tmp/station"
run_java server.LockoutPersistenceTest
run_java server.EmployeeAccessTest
run_java admin.AccessAdminTest
run_java server.RetiredFacesTest
mkdir "$tmp/events"
FRACS_LOG_DIR="$tmp/events" run_java test.AuthInputValidationTest
grep -q '"cause":"ReferenceUnavailable"' "$tmp/events"/*.jsonl
if grep -qF 'demo02' "$tmp/events"/*.jsonl; then exit 1; fi
)
