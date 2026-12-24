# Source from the project root after Maven has compiled the tests.
JDK=$(/usr/libexec/java_home -v '21+')/bin
CP="$PWD/target/test-classes:$PWD/target/classes:$(cat target/runtime.classpath)"

stage_native_libraries() {
    local library platform directory
    library=$("$JDK/java" -cp "$CP" face.NativeLibraries --path) || return 1
    platform=$("$JDK/java" -cp "$CP" util.RuntimePlatform | sed -n 's/^platform=//p')
    directory="$1/native/$platform"
    mkdir -p "$directory"
    cp "$library" "$directory/"
    if [[ "$library" = *.dll ]]; then cp "$(dirname "$library")/dxcompiler.dll" "$directory/"; fi
}
