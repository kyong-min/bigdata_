#!/bin/bash
set -eu
cd "$(dirname "$0")/.."
umask 077
JDK=$(/usr/libexec/java_home -v '21+')/bin
./java.sh build
tmp=$(mktemp -d)
trap 'rm -rf -- "$tmp"' EXIT
export BACKUP_DIR="$tmp/files" BACKUP_KEY="$tmp/key" FACE_KEY_FILE="$tmp/other"
mkdir "$BACKUP_DIR"
openssl rand 32 > "$BACKUP_KEY"
openssl rand 32 > "$FACE_KEY_FILE"
"$JDK/javac" --release 21 -cp 'output/app:lib/*' -d "$tmp/classes" tests/java/*/*.java
mkdir "$tmp/timeout"
touch "$tmp/mock"
BACKUP_DIR="$tmp/timeout" BACKUP_CNF="$tmp/other" BACKUP_SOCKET="$tmp/mock" \
    "$JDK/java" -cp "$tmp/classes:output/app:lib/*" ops.BackupTimeoutTest
for test in util.MySqlTlsTest server.ChallengesTest client.CapturePaceTest server.MatcherResponseTest face.FaceTest ops.OpsTest face.Vision "$@"; do
    "$JDK/java" --enable-native-access=ALL-UNNAMED -cp "$tmp/classes:output/app:lib/*" "$test"
done
