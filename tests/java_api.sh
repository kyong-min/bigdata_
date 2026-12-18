# Sourced inside disposable registry_mysql.sh only.
export REG_API_BIND=127.0.0.1 REG_API_HOST=127.0.0.1 REG_API_PORT=43490
export REG_API_CA="$tmp/ca.crt" REG_API_CERT="$tmp/server.crt" REG_API_KEY="$tmp/server.pk8"
export REG_STATUS_TOKEN_FILE="$tmp/status" REG_API_ACCOUNTS="$tmp/accounts"
for name in server client; do
  openssl pkcs8 -topk8 -nocrypt -in "$tmp/$name.key" -out "$tmp/$name.pk8"
done
openssl rand -hex 32 > "$tmp/status"
openssl rand -hex 32 > "$tmp/token"
openssl rand 32 > "$tmp/local"
digest=$(tr -d '\n' < "$tmp/token" | shasum -a 256 | cut -d' ' -f1)
printf '{"%s":["api_east","%s/dbpw"]}' "$digest" "$tmp" > "$tmp/accounts"
mkdir -p "$tmp/station/fracs/dataset"
station() (
    unset FACE_REGISTRY_HOST FACE_REGISTRY_DB FACE_REGISTRY_PORT FACE_REGISTRY_PASSWORD FACE_REGISTRY_PASSWORD_FILE FACE_REGISTRY_KEY_FILE REG_API_ACCOUNTS
    export REG_API_CERT="$tmp/client.crt" REG_API_KEY="$tmp/client.pk8" REG_API_TOKEN_FILE="$tmp/token" FACE_KEY_FILE="$tmp/local"
    cd "$tmp/station"
    run_java "$@"
)
stop_api() {
    if [ -n "${pid:-}" ]; then kill "$pid" 2>/dev/null || true; wait "$pid" || true; pid=; fi
}
trap stop_api EXIT
for mode in failure live fixture; do
    main=registration.RegistrationServer
    database=fracs_registry_test
    if [ "$mode" = failure ]; then database=fracs_missing_test; fi
    if [ "$mode" = fixture ]; then main='registration.RegistryIT$Fixture'; fi
    FACE_REGISTRY_DB="$database" "$JDK/java" --enable-native-access=ALL-UNNAMED -cp "$CP" "$main" >"$tmp/service.log" 2>&1 &
    pid=$!
    for i in {1..40}; do
        kill -0 "$pid" || { tail -20 "$tmp/service.log"; exit 1; }
        grep -q '"event":"API_READY"' "$tmp/service.log" && break
        sleep .2
    done
    for i in {1..25}; do
        status=$(station ops.Monitor gui)
        case "$status" in "OK OK OK "*|"OK FAIL OK "*) break;; esac
        sleep .2
    done
    echo "Java status $status"
    if [ "$mode" = failure ]; then
        [[ $status == "OK FAIL OK "* ]]
        kill -9 "$pid"
    else
        [[ $status == "OK OK OK "* ]]
        station registration.ClientIT "$mode"
        grep -q '"event":"API_START_ENROLLMENT".*"status":403' "$tmp/service.log"
        if grep -qFf "$tmp/token" "$tmp/service.log"; then exit 1; fi
        if [ "$mode" = live ]; then station admin.ApiStatusTest; fi
    fi
    stop_api
    [[ $(station ops.Monitor gui) == "DOWN "* ]]
done
trap - EXIT
