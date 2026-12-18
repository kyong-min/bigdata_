#!/bin/bash
set -eu
cd "$(dirname "$0")/.."
umask 077
root=$PWD
./mvnw -B -ntp test-compile
. tests/classpath.sh
tmp=$(mktemp -d)
trap 'rm -rf -- "$tmp"' EXIT
mkdir -p "$tmp/station/fracs" "$tmp/station/lib"
cp lib/libmediapipe.dylib "$tmp/station/lib/"
cp fracs/*.onnx fracs/face_landmarker.task "$tmp/station/fracs/"
export FACE_KEY_FILE="$tmp/key"
openssl rand 32 > "$FACE_KEY_FILE"
cd "$tmp/station"
run_test() {
    "$JDK/java" --enable-native-access=ALL-UNNAMED -cp "$CP" "$@"
}
run_test server.MatcherResponseTest
run_test server.MatcherBenchmark "$root/output/att_faces.zip"
