package util;

import java.util.Map;

/** SHA-256 pins for the 64-bit C libraries from the MediaPipe 1.4.0 wheels. */
public record MediaPipeBundle(String filename, String sha256, String dxCompilerSha256) {
    private static final Map<String, MediaPipeBundle> BUNDLES = Map.of(
            "macos-arm64", new MediaPipeBundle("libmediapipe.dylib",
                    "59c8a27a3509a0cb788c17adc39fe5774a85f477536770cba67922980e5cff0a", null),
            "windows-x64", new MediaPipeBundle("libmediapipe.dll",
                    "ac9d4a1fd9869dfce2d66ccca5bb6f658c0b66421d75a9226d8364c28021af3d",
                    "b86a738ece4c05dbe2d9bbb29668a2ccb28a0740773c9b027cdc61e8d07b4d75"),
            "windows-arm64", new MediaPipeBundle("libmediapipe.dll",
                    "0a70a87aaaf92eb46e99ce19cad27090f26ccb19f9d31d14d83279e6544d1ade",
                    "7bce55ceb9438e5d8d3d147cc5b2cd0327908070ec67c428a71622a41d7a99a6"),
            "linux-x64", new MediaPipeBundle("libmediapipe.so",
                    "09af6d1d924be6c3391c428e24f30f5e217f33fce16a6d50c10231509622a259", null),
            "linux-arm64", new MediaPipeBundle("libmediapipe.so",
                    "26be3dbeed7077afeeb1339a28af96ae3fe4b04783a634f3aef1e00fe97a461d", null));

    public static MediaPipeBundle forPlatform(RuntimePlatform platform) {
        return BUNDLES.get(platform.id());
    }
}
