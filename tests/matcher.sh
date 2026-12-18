#!/bin/bash
set -eu
cd "$(dirname "$0")/.."
umask 077
root=$PWD
jdk=$(/usr/libexec/java_home -v '21+')/bin
./java.sh build
tmp=$(mktemp -d)
trap 'rm -rf -- "$tmp"' EXIT
mkdir -p "$tmp/station/fracs" "$tmp/station/lib"
cp lib/libmediapipe.dylib "$tmp/station/lib/"
cp fracs/*.onnx fracs/face_landmarker.task "$tmp/station/fracs/"
export FACE_KEY_FILE="$tmp/key"
openssl rand 32 > "$FACE_KEY_FILE"
"$jdk/javac" --release 21 -cp 'output/app:lib/*' -d "$tmp/classes" tests/java/server/Matcher*.java
cd "$tmp/station"
run_test() {
    "$jdk/java" --enable-native-access=ALL-UNNAMED -cp "$tmp/classes:$root/output/app:$root/lib/*" "$@"
}
run_test server.MatcherResponseTest
run_test server.MatcherBenchmark "$root/output/att_faces.zip"
