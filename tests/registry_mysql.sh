set -eu
tmp=$(mktemp -d /private/tmp/fracsregistry.XXXXXXXX)
bin=/usr/local/mysql/bin
port=43489
export FACE_REGISTRY_HOST=127.0.0.1 FACE_REGISTRY_PORT="$port" FACE_REGISTRY_DB=fracs_registry_test

export FACE_REGISTRY_PASSWORD=$(openssl rand -hex 20)
"$bin/mysqld" --no-defaults --initialize-insecure --datadir="$tmp/data" --basedir=/usr/local/mysql --log-error="$tmp/mysql.log" || { tail "$tmp/mysql.log"; exit 1; }

export MYSQL_PWD=$(openssl rand -hex 24)
printf "ALTER USER 'root'@'localhost' IDENTIFIED BY '%s';\n" "$MYSQL_PWD" > "$tmp/init.sql"
"$bin/mysqld" --no-defaults --init-file="$tmp/init.sql" --datadir="$tmp/data" --basedir=/usr/local/mysql --bind-address=127.0.0.1 --mysqlx=OFF --port="$port" --socket="$tmp/mysql.sock" --pid-file="$tmp/db.pid" --log-error="$tmp/mysql.log" --daemonize || { tail "$tmp/mysql.log"; exit 1; }
ROOT_TEST_PWD="$MYSQL_PWD"
trap 'MYSQL_PWD="$ROOT_TEST_PWD" "$bin/mysqladmin" --no-defaults -uroot -S "$tmp/mysql.sock" shutdown && rm -rf -- "$tmp"' EXIT
"$bin/mysql" --no-defaults -uroot -S "$tmp/mysql.sock" <<SQL
CREATE DATABASE fracs_registry_test;
USE fracs_registry_test;
source DB/employee_access_db.sql
source DB/upgrade_face_registry.sql
source DB/upgrade_face_registry.sql
source DB/upgrade_enrollment.sql
source DB/upgrade_enrollment.sql
INSERT INTO face_importer VALUES ('west');
INSERT INTO employinfo(emp_id,name) VALUES ('A','test'),('B','test'),('C','test'),('D','test'),('E','test');
INSERT INTO employee_access SELECT emp_id,'ACTIVE',0 FROM employinfo;
ALTER TABLE face_review_history ADD CONSTRAINT simulate_failure CHECK(emp_id <> 'D');
INSERT INTO face_registrar VALUES ('east','EAST',1),('west','WEST',1);
CREATE USER 'east'@'127.0.0.1' IDENTIFIED BY '$FACE_REGISTRY_PASSWORD';
CREATE USER 'west'@'127.0.0.1' IDENTIFIED BY '$FACE_REGISTRY_PASSWORD';
GRANT SELECT(emp_id,name,department) ON fracs_registry_test.employinfo TO 'east'@'127.0.0.1','west'@'127.0.0.1';
GRANT SELECT(emp_id,employment_status) ON fracs_registry_test.employee_access TO 'east'@'127.0.0.1','west'@'127.0.0.1';
GRANT SELECT(enrollment_id) ON fracs_registry_test.face_enrollment_history TO 'east'@'127.0.0.1','west'@'127.0.0.1';
GRANT SELECT,INSERT ON fracs_registry_test.face_registry TO 'east'@'127.0.0.1','west'@'127.0.0.1';
GRANT SELECT ON fracs_registry_test.face_registrar TO 'east'@'127.0.0.1','west'@'127.0.0.1';
GRANT SELECT (enrollment_id) ON fracs_registry_test.face_review_history TO 'east'@'127.0.0.1';
GRANT SELECT ON fracs_registry_test.face_review_history TO 'west'@'127.0.0.1';
GRANT EXECUTE ON PROCEDURE fracs_registry_test.manage_employee_access TO 'west'@'127.0.0.1';
SQL
unset MYSQL_PWD
TEST_API_KEY="$tmp/central" .venv/bin/python fracs/verify_registry.py
. tests/registration_api.sh
MYSQL_PWD="$ROOT_TEST_PWD" "$bin/mysqladmin" --no-defaults -uroot -S "$tmp/mysql.sock" shutdown
"$bin/mysqld" --no-defaults --datadir="$tmp/data" --basedir=/usr/local/mysql --bind-address=127.0.0.1 --mysqlx=OFF --port="$port" --socket="$tmp/mysql.sock" --pid-file="$tmp/db.pid" --log-error="$tmp/mysql.log" --daemonize
. tests/backup.sh
export EMPLOYEE_DB_URL="jdbc:mysql://127.0.0.1:$port/fracs_registry_test"
export EMPLOYEE_DB_USER=west
export EMPLOYEE_DB_PASSWORD="$FACE_REGISTRY_PASSWORD"
JDK=$(/usr/libexec/java_home -v 24)/bin
"$JDK/javac" --release 21 -cp 'lib/*' -d "$tmp/classes" src/*/*.java fracs/DuplicateReview*.java fracs/EnrollmentReview.java
"$JDK/java" -cp "$tmp/classes:lib/*" admin.ReviewHistoryTest
"$JDK/java" -cp "$tmp/classes:lib/*" DuplicateReviewTest
