package face;

import static java.nio.charset.StandardCharsets.UTF_8;

import util.AuthInput;

import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.*;
import java.util.*;

import javax.crypto.Cipher;
import javax.crypto.spec.*;

public final class Filesafe {
    public static final Path ROOT = Path.of("fracs").toAbsolutePath().normalize();
    public static final Path DATA = ROOT.resolve("dataset");
    public static final int LIMIT = 5 * 1024 * 1024;
    private static final byte[] MAGIC = "FRACS01".getBytes(UTF_8);
    private static final SecureRandom RNG = new SecureRandom();

    private Filesafe() {}

    public static String env(String key) {
        String value = System.getenv(key);
        if (value == null || value.isBlank()) throw new IllegalArgumentException("Missing " + key);
        return value;
    }

    public static byte[] random(int n) {
        byte[] out = new byte[n];
        RNG.nextBytes(out);
        return out;
    }

    public static String hash(byte[] bytes) throws GeneralSecurityException {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    public static Path privatePath(Path file) throws IOException {
        if (!file.isAbsolute()
                || Files.isSymbolicLink(file)
                || file.toRealPath().startsWith(ROOT.getParent().toRealPath())
                || Files.getPosixFilePermissions(file).stream()
                        .anyMatch(p -> !p.name().startsWith("OWNER_")))
            throw new IOException("Unsafe private path");
        return file.toRealPath();
    }

    private static InputStream open(Path file) throws IOException {
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)
                || Files.isSymbolicLink(file.getParent())) throw new IOException("Invalid file");
        return Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS);
    }

    static String hashFile(Path file, long limit) throws IOException, GeneralSecurityException {
        try (var input = open(file)) {
            return hashStream(input, limit);
        }
    }

    static String hashStream(InputStream input, long limit) throws IOException, GeneralSecurityException {
        var digest = MessageDigest.getInstance("SHA-256");
        byte[] buffer = new byte[64 * 1024];
        for (int n; (n = input.read(buffer)) != -1; ) {
            limit -= n;
            if (limit < 0) throw new IOException("File too large");
            digest.update(buffer, 0, n);
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    public static byte[] read(Path file, int limit) throws IOException {
        try (var input = open(file)) {
            byte[] data = input.readNBytes(limit + 1);
            if (data.length > limit) throw new IOException("File too large");
            return data;
        }
    }

    public static String secret(String env) throws IOException {
        return new String(read(privatePath(Path.of(env(env))), 4096), UTF_8).strip();
    }

    public static byte[] key(Path file) throws IOException {
        byte[] key = read(privatePath(file), 32);
        if (key.length != 32) throw new IOException("Invalid key");
        return key;
    }

    public static Path localKey() {
        return Path.of(
                System.getenv()
                        .getOrDefault(
                                "FACE_KEY_FILE",
                                System.getProperty("user.home") + "/.fracs/enrollment.key"));
    }

    public static byte[] crypt(boolean seal, byte[] key, byte[] aad, byte[] input)
            throws GeneralSecurityException {
        if (!seal && input.length < 28) throw new GeneralSecurityException("Truncated ciphertext");
        byte[] nonce = seal ? random(12) : Arrays.copyOf(input, 12);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(
                seal ? Cipher.ENCRYPT_MODE : Cipher.DECRYPT_MODE,
                new SecretKeySpec(key, "AES"),
                new GCMParameterSpec(128, nonce));
        cipher.updateAAD(aad);
        if (!seal) return cipher.doFinal(input, 12, input.length - 12);
        byte[] blob = Arrays.copyOf(nonce, input.length + 28);
        cipher.doFinal(input, 0, input.length, blob, 12);
        return blob;
    }

    public static Path photo(String id) {
        if (!AuthInput.isValidEmployeeId(id) || Files.isSymbolicLink(DATA))
            throw new IllegalArgumentException();
        return DATA.resolve(id + ".face");
    }

    public static byte[] decrypt(String id) throws Exception {
        return decrypt(photo(id), id);
    }

    static byte[] decrypt(Path path, String id) throws Exception {
        if (!AuthInput.isValidEmployeeId(id)) throw new IllegalArgumentException();
        byte[] blob = read(path, LIMIT + 35);
        if (!Arrays.equals(Arrays.copyOf(blob, 7), MAGIC)) throw new IOException("Unknown format");
        return crypt(
                false,
                key(localKey()),
                ("FRACS01" + id).getBytes(UTF_8),
                Arrays.copyOfRange(blob, 7, blob.length));
    }

    public interface Commit {
        void run() throws Exception;
    }

    public static void publish(String id, byte[] jpeg, Commit commit) throws Exception {
        Path target = photo(id);
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS) || jpeg.length > LIMIT)
            throw new IOException("Existing or invalid photo");
        byte[] blob = crypt(true, key(localKey()), ("FRACS01" + id).getBytes(UTF_8), jpeg);
        Path stage =
                Files.createTempFile(
                        DATA,
                        ".enroll",
                        ".tmp",
                        PosixFilePermissions.asFileAttribute(
                                PosixFilePermissions.fromString("rw-------")));
        try {
            try (var out = new FileOutputStream(stage.toFile())) {
                out.write(MAGIC);
                out.write(blob);
                out.getFD().sync();
            }
            commit.run();
            Files.createLink(target, stage);
        } finally {
            Files.deleteIfExists(stage);
        }
    }
}
