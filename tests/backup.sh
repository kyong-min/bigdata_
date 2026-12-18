# Sourced only inside the isolated registry test server.
(
set -eu
umask 077
export BACKUP_SOCKET="$tmp/mysql.sock" BACKUP_DIR="$tmp/archive" BACKUP_CNF="$tmp/client.cnf"
export BACKUP_KEY="$tmp/key" BACKUP_DB=fracs_registry_test BACKUP_KEEP=2
mkdir "$BACKUP_DIR"
openssl rand 32 > "$BACKUP_KEY"
printf '[client]\nuser=root\npassword=%s\n' "$ROOT_TEST_PWD" > "$BACKUP_CNF"
backup_test() { run_java ops.Backup "$@"; }
query_test() { MYSQL_PWD="$ROOT_TEST_PWD" "$bin/mysql" --no-defaults -uroot -S "$BACKUP_SOCKET" -N -B "$@"; }
query_test "$BACKUP_DB" -e "INSERT INTO auth_lockout(emp_id,locked_until) VALUES('B',123456); UPDATE employee_access SET access_enabled=1 WHERE emp_id='B';"
backup_test schedule > "$tmp/job.plist"
plutil -lint "$tmp/job.plist"
# Block a real dump in the disposable database. The lock expires even on test failure.
query_test "$BACKUP_DB" -e "LOCK TABLES employinfo WRITE; SELECT GET_LOCK('fracs_timeout_ready',0); SELECT SLEEP(8); UNLOCK TABLES" > /dev/null &
blocker=$!
for attempt in {1..30}; do
  ready=$(query_test -e "SELECT IS_USED_LOCK('fracs_timeout_ready') IS NOT NULL")
  if [ "$ready" = 1 ]; then break; fi
  sleep 0.1
done
test "$ready" = 1
code=0
BACKUP_IDLE_SECONDS=1 BACKUP_TIMEOUT_SECONDS=4 backup_test backup 2>"$tmp/stall.log" || code=$?
test "$code" = 124 || { cat "$tmp/stall.log"; exit 1; }
grep -q 'timeout' "$tmp/stall.log"
test -z "$(find "$BACKUP_DIR" -name '*.tmp' -o -name '*.enc')"
wait "$blocker"
echo "PASS blocked mysqldump timed out without publishing an archive"
backup_test backup
backup_test backup
file=$(backup_test backup)
test "$(find "$BACKUP_DIR" -name '*.enc' | wc -l)" -eq 2
backup_test verify "$file"
head -c 80 "$BACKUP_DIR/$file" > "$BACKUP_DIR/bad"
if backup_test restore bad fracs_recovery_test; then exit 1; fi
if BACKUP_DB=missing_db backup_test backup; then exit 1; fi
backup_test restore "$file" fracs_recovery_test
if backup_test restore "$file" fracs_recovery_test; then exit 1; fi
test "$(query_test fracs_recovery_test -e "SELECT locked_until FROM auth_lockout WHERE emp_id='B'; SELECT SUM(access_enabled) FROM employee_access; SELECT SUM(enabled) FROM face_registrar; SELECT COUNT(*) FROM information_schema.triggers WHERE trigger_schema=DATABASE(); SELECT COUNT(*) FROM information_schema.routines WHERE routine_schema=DATABASE()")" = "$(printf '123456\n0\n0\n5\n1')"
for table in face_registry face_enrollment_history face_review_history employinfo; do
  diff <(query_test "$BACKUP_DB" -e "SELECT * FROM $table ORDER BY emp_id") \
       <(query_test fracs_recovery_test -e "SELECT * FROM $table ORDER BY emp_id") >/dev/null
done
echo "PASS encrypted backup, rotation, corruption, isolated recovery and policy lockdown"
)
