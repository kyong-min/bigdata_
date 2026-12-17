#!/bin/sh
set -eu
cd "$(dirname "$0")"
if [ -x /usr/libexec/java_home ]; then
  JAVA_HOME=$(/usr/libexec/java_home -v '21+')
fi
classes=output/app
if [ "$1" = build ]; then
  mkdir -p "$classes"
  "$JAVA_HOME/bin/javac" --release 21 -encoding UTF-8 -cp 'lib/*' -d "$classes" src/*/*.java
  exit
fi
exec "$JAVA_HOME/bin/java" --enable-native-access=ALL-UNNAMED -cp "$classes:lib/*" "$@"
