#!/bin/bash
set -eu
cd "$(dirname "$0")/.."
umask 077
./mvnw -B -ntp test
. tests/classpath.sh
for test in "$@"; do
    "$JDK/java" --enable-native-access=ALL-UNNAMED -cp "$CP" "$test"
done
