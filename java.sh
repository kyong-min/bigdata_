#!/bin/sh
set -eu
cd "$(dirname "$0")"
if [ "${1:-}" = build ]; then
  exec ./mvnw -B -ntp compile
fi
if [ -x /usr/libexec/java_home ]; then
  JAVA_HOME=$(/usr/libexec/java_home -v '21+')
fi
if [ ! -s target/runtime.classpath ] || [ ! -d target/classes ]; then
  echo 'Run ./java.sh build before launching the application.' >&2
  exit 1
fi
exec "$JAVA_HOME/bin/java" --enable-native-access=ALL-UNNAMED \
  -cp "$PWD/target/classes:$(cat target/runtime.classpath)" "$@"
