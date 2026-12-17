# Sourced only by registry_mysql.sh, with a disposable MySQL server.
(
set -eu
umask 077
export FACE_REGISTRY_KEY_FILE="$tmp/central"
openssl rand -hex 24 > "$tmp/dbpw"
sed 's/employee_access_db/fracs_registry_test/g' DB/registration_principal.sql > "$tmp/grants.sql"
MYSQL_PWD="$ROOT_TEST_PWD" "$bin/mysql" --no-defaults -uroot -S "$tmp/mysql.sock" fracs_registry_test <<SQL
source DB/upgrade_registration_api.sql
source DB/retire_station.sql
INSERT INTO employinfo(emp_id,name) VALUES ('F','API test');
INSERT INTO employee_access VALUES ('F','ACTIVE',0);
CREATE USER 'api_east'@'127.0.0.1' IDENTIFIED BY '$(cat "$tmp/dbpw")';
source $tmp/grants.sql
-- Simulate a stale active legacy mapping with INSERT still granted.
UPDATE face_registrar SET enabled=1 WHERE login_name='west';
SQL
if MYSQL_PWD="$FACE_REGISTRY_PASSWORD" "$bin/mysql" --no-defaults --protocol TCP -h127.0.0.1 -P "$port" -ueast -e 'SELECT 1' 2>/dev/null; then exit 1; fi
echo "PASS former station login locked"
if MYSQL_PWD="$FACE_REGISTRY_PASSWORD" "$bin/mysql" --no-defaults --protocol TCP -h127.0.0.1 -P "$port" -uwest fracs_registry_test 2>"$tmp/denied" <<'SQL'
START TRANSACTION;
INSERT INTO face_registry(emp_id,branch,enrollment_id,encrypted_vector,encrypted_photo,approvals)
VALUES ('F','WEST',UUID(),REPEAT('x',540),'fixture',JSON_ARRAY());
ROLLBACK;
SQL
then exit 1; fi
grep -q 'API account required' "$tmp/denied"
MYSQL_PWD="$ROOT_TEST_PWD" "$bin/mysql" --no-defaults -uroot -S "$tmp/mysql.sock" fracs_registry_test -e "UPDATE face_registrar SET enabled=0 WHERE login_name='west'"
echo "PASS DB guard rejects direct INSERT from active legacy registrar"
cat > "$tmp/ca.conf" <<'CONF'
[req]
distinguished_name=dn
x509_extensions=ca
[dn]
[ca]
basicConstraints=critical,CA:TRUE
keyUsage=critical,keyCertSign,cRLSign
subjectKeyIdentifier=hash
CONF
openssl req -config "$tmp/ca.conf" -x509 -newkey rsa:2048 -nodes -days 1 -subj /CN=TestCA -keyout "$tmp/ca.key" -out "$tmp/ca.crt" 2>/dev/null
for name in server client; do
    openssl req -newkey rsa:2048 -nodes -subj /CN="$name" -keyout "$tmp/$name.key" -out "$tmp/$name.csr" 2>/dev/null
    printf 'subjectAltName=IP:127.0.0.1\nbasicConstraints=CA:FALSE\nkeyUsage=digitalSignature,keyEncipherment\nauthorityKeyIdentifier=keyid:always\nsubjectKeyIdentifier=hash\n' > "$tmp/ext"
    openssl x509 -req -in "$tmp/$name.csr" -CA "$tmp/ca.crt" -CAkey "$tmp/ca.key" -CAcreateserial -days 1 -extfile "$tmp/ext" -out "$tmp/$name.crt" 2>/dev/null
done
.venv/bin/python tests/verify_api.py "$tmp"
.venv/bin/python tests/verify_ops.py "$tmp"
MYSQL_PWD="$ROOT_TEST_PWD" "$bin/mysql" --no-defaults -uroot -S "$tmp/mysql.sock" fracs_registry_test -N -B -e "SELECT COUNT(*) FROM face_enrollment_history WHERE emp_id='F' AND branch='EAST' AND registered_by LIKE 'api_east@%' AND method='LIVE_9_BADGE'" | grep -qx 1
)
