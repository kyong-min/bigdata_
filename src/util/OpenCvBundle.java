package util;

import java.util.Map;

/** SHA-256 of the uncompressed native entries in OpenPnP OpenCV 4.9.0-0. */
public record OpenCvBundle(String resource, String sha256) {
    private static final Map<String, OpenCvBundle> BUNDLES = Map.of(
            "macos-arm64", new OpenCvBundle("/nu/pattern/opencv/osx/ARMv8/libopencv_java490.dylib",
                    "95584d05e00814137140295154f267f0deb3a0839c7278aecb389a45781da77b"),
            "macos-x64", new OpenCvBundle("/nu/pattern/opencv/osx/x86_64/libopencv_java490.dylib",
                    "2fb0432d892c65e5e11734da13bb506545fbf6152dc9fadaafd87b0b55cac12f"),
            "windows-x86", new OpenCvBundle("/nu/pattern/opencv/windows/x86_32/opencv_java490.dll",
                    "6ac61111cceed60ec9c4dcd37d20218d14c0cafe487dde32393caf8fa3b5d329"),
            "windows-x64", new OpenCvBundle("/nu/pattern/opencv/windows/x86_64/opencv_java490.dll",
                    "ab87f37830a5fd4d1f2acee8be393e20a7da2027bb298ffef7d5080f8ced06df"),
            "linux-arm32", new OpenCvBundle("/nu/pattern/opencv/linux/ARMv7/libopencv_java490.so",
                    "11045080e371f215e1db8b0d62ab6cdf505ca39fde0bfe8a9387abed4a8fd88a"),
            "linux-arm64", new OpenCvBundle("/nu/pattern/opencv/linux/ARMv8/libopencv_java490.so",
                    "8d34a5dedf71b5343176627f9d0ef70dda9540cd5050fa3088cba032e92cb396"),
            "linux-x64", new OpenCvBundle("/nu/pattern/opencv/linux/x86_64/libopencv_java490.so",
                    "4698bfd0c5d8b032649a9edc32882dcc085c990964350a8ac8e27848fd8e1142"));

    public static OpenCvBundle forPlatform(RuntimePlatform platform) {
        return BUNDLES.get(platform.id());
    }
}
