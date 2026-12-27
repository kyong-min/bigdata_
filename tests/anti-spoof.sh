#!/bin/bash
set -eu
cd "$(dirname "$0")/.."
umask 077
. tests/classpath.sh
tmp=$(mktemp -d)
trap 'rm -rf -- "$tmp"' EXIT
mkdir -p "$tmp/station/fracs" "$tmp/station/output"
stage_native_libraries "$tmp/station"
cp fracs/face*.onnx fracs/face_landmarker.task "$tmp/station/fracs/"
cp fracs/minifasnet_v2.onnx "$tmp/model"
for id in T1 F1 F2; do
    if [[ -f "output/pad-$id.jpg" ]]; then
        cp "output/pad-$id.jpg" "$tmp/station/output/"
    else
        curl -fsSL --max-time 30 "https://raw.githubusercontent.com/minivision-ai/Silent-Face-Anti-Spoofing/master/images/sample/image_$id.jpg" -o "$tmp/station/output/pad-$id.jpg"
    fi
done
cd "$tmp/station"
shasum -a 256 -c <<'HASHES'
4b11b5d7a8a8e4a88f5f16a5426a0a7692e39e5bb45bb03b4ebe5e1606336860  output/pad-F1.jpg
fbbea73450ae9d9bb555c8ccac77bf39d234261fe3be4190e3ed2999690c485f  output/pad-F2.jpg
f4455149f488f76205fdee5499ec5261d08ef6279a1cff7b778ea85405331e94  output/pad-T1.jpg
HASHES
run_java() { "$JDK/java" --enable-native-access=ALL-UNNAMED -cp "$CP" "$@"; }
export FACE_KEY_FILE="$tmp/key"
openssl rand 32 > "$FACE_KEY_FILE"
check_startup() {
    local code=0
    run_java face.Matcher --check > check.log 2>&1 || code=$?
    if [[ $code != "$1" ]]; then tail -10 check.log; exit 1; fi
}
check_startup 12
printf 'corrupt' > fracs/minifasnet_v2.onnx
check_startup 12
cp "$tmp/model" fracs/minifasnet_v2.onnx
check_startup 14
run_java face.AntiSpoofSmoke
echo "PASS missing, corrupt and valid model startup plus three PAD fixtures"
if [[ ${1:-} == --benchmark ]]; then
    run_java face.InferenceBenchmark
fi
