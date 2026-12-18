# Source from the project root after Maven has compiled the tests.
JDK=$(/usr/libexec/java_home -v '21+')/bin
CP="$PWD/target/test-classes:$PWD/target/classes:$(cat target/runtime.classpath)"
