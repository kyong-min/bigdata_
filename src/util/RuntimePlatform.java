package util;

import java.util.Locale;

/** Native code must match the running JVM, including when the JVM runs under emulation. */
public record RuntimePlatform(Os os, Cpu cpu) {
    public enum Os { MACOS, WINDOWS, LINUX, UNKNOWN }
    public enum Cpu { ARM64, X64, X86, ARM32, UNKNOWN }

    private static final RuntimePlatform CURRENT =
            detect(System.getProperty("os.name"), System.getProperty("os.arch"));

    public static RuntimePlatform current() {
        return CURRENT;
    }

    private static String normalize(String value) {
        return value == null ? "" : value.strip().toLowerCase(Locale.ROOT);
    }

    static RuntimePlatform detect(String osName, String architecture) {
        String name = normalize(osName);
        Os os = switch (name) {
            case "mac os x", "mac os", "macos", "darwin" -> Os.MACOS;
            case "linux" -> Os.LINUX;
            default -> name.equals("windows") || name.startsWith("windows ") ? Os.WINDOWS : Os.UNKNOWN;
        };
        Cpu cpu = switch (normalize(architecture)) {
            case "aarch64", "arm64" -> Cpu.ARM64;
            case "amd64", "x86_64", "x86-64", "x64" -> Cpu.X64;
            case "x86", "i386", "i486", "i586", "i686" -> Cpu.X86;
            case "arm", "arm32", "armv7", "armv7l" -> Cpu.ARM32;
            default -> Cpu.UNKNOWN;
        };
        return new RuntimePlatform(os, cpu);
    }

    public String id() {
        return (os.name() + "-" + cpu.name()).toLowerCase(Locale.ROOT);
    }

    /** This describes the pinned MediaPipe ABI, not the presence of the local files. */
    public boolean hasMediaPipeBinding() {
        return MediaPipeBundle.forPlatform(this) != null;
    }

    /** OpenPnP OpenCV 4.9.0-0 jar contents. */
    public boolean hasOpenCvBinding() {
        return switch (os) {
            case MACOS -> cpu == Cpu.ARM64 || cpu == Cpu.X64;
            case WINDOWS -> cpu == Cpu.X64 || cpu == Cpu.X86;
            case LINUX -> cpu == Cpu.X64 || cpu == Cpu.ARM64 || cpu == Cpu.ARM32;
            default -> false;
        };
    }

    public boolean hasVisionBindings() {
        return hasMediaPipeBinding() && hasOpenCvBinding();
    }

    public void requireMediaPipe() {
        if (!hasMediaPipeBinding())
            throw new UnsupportedOperationException("Unsupported MediaPipe platform " + id());
    }

    public static void main(String[] args) {
        var platform = current();
        System.out.println("platform=" + platform.id());
        System.out.println("opencvBinding=" + (platform.hasOpenCvBinding() ? "supported" : "unsupported"));
        System.out.println("mediapipeBinding=" + (platform.hasMediaPipeBinding() ? "supported" : "unsupported"));
    }
}
