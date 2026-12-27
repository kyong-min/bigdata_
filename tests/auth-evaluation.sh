#!/bin/bash
set -eu
cd "$(dirname "$0")/.."
umask 077
./mvnw -B -ntp test-compile
. tests/classpath.sh
"$JDK/java" --enable-native-access=ALL-UNNAMED -cp "$CP" face.Baseline
