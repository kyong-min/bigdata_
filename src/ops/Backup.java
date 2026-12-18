package ops;

import static face.Filesafe.env;

import static java.nio.charset.StandardCharsets.UTF_8;

import face.Filesafe;
import util.Events;
import util.Events.Code;

import java.io.*;
import java.nio.*;
import java.nio.channels.*;
import java.nio.file.*;
import java.security.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.Pattern;

import javax.crypto.*;
import javax.crypto.spec.*;

public final class Backup {
    private static final int BLOCK = 1024 * 1024;
    private final Path folder;
    private final byte[] key;
    private final String base = Files.readString(Path.of("DB/employee_access_db.sql"));
    private final String extra = Files.readString(Path.of("DB/upgrade_enrollment.sql"));
    private final String guard = Files.readString(Path.of("DB/upgrade_registration_api.sql"));
    private final byte[] legacy = magic("FRACS-DB1", base),
            magic = magic("FRACS-DB2", base + extra);

    interface Launcher {
        Process start(List<String> command) throws IOException;
    }

    private final BackupDeadline deadline;
    private final Launcher launcher;

    Backup() throws Exception {
        this(new BackupDeadline(false), Backup::run);
    }

    Backup(BackupDeadline deadline, Launcher launcher) throws Exception {
        this.deadline = deadline;
        this.launcher = launcher;
        folder = Filesafe.privatePath(Path.of(env("BACKUP_DIR")));
        Path secret = Filesafe.privatePath(Path.of(env("BACKUP_KEY")));
        if (secret.startsWith(folder)) throw new IOException("Backup key inside archive");
        key = Filesafe.key(secret);
    }

    private static byte[] magic(String name, String schema) throws Exception {
        return ByteBuffer.allocate(41)
                .put(name.getBytes(UTF_8))
                .put(MessageDigest.getInstance("SHA-256").digest(schema.getBytes(UTF_8)))
                .array();
    }

    private static byte[] block(
            boolean seal, byte[] derived, byte[] header, long index, byte[] data) throws Exception {
        var cipher = Cipher.getInstance("AES/GCM/NoPadding");
        byte[] nonce = ByteBuffer.allocate(12).putInt(0).putLong(index).array();
        cipher.init(
                seal ? Cipher.ENCRYPT_MODE : Cipher.DECRYPT_MODE,
                new SecretKeySpec(derived, "AES"),
                new GCMParameterSpec(128, nonce));
        cipher.updateAAD(header);
        return cipher.doFinal(data);
    }

    private byte[] derive(byte[] header) throws Exception {
        Mac hmac = Mac.getInstance("HmacSHA256");
        hmac.init(new SecretKeySpec(key, "HmacSHA256"));
        return hmac.doFinal(header);
    }

    void encrypt(InputStream in, OutputStream dest) throws Exception {
        var out = new DataOutputStream(dest);
        byte[] header = ByteBuffer.allocate(57).put(magic).put(Filesafe.random(16)).array();
        out.write(header);
        byte[] derived = derive(header);
        for (long i = 0; ; i++) {
            deadline.check();
            byte[] data = in.readNBytes(BLOCK);
            byte[] blob = block(true, derived, header, i, data);
            out.writeInt(blob.length);
            out.write(blob);
            if (data.length == 0) return;
        }
    }

    void verify(Path path, OutputStream out) throws Exception {
        try (var in = new DataInputStream(Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS))) {
            byte[] header = in.readNBytes(57), prefix = Arrays.copyOf(header, 41);
            if (header.length != 57
                    || !Arrays.equals(prefix, magic) && !Arrays.equals(prefix, legacy))
                throw new IOException("Schema mismatch");
            byte[] derived = derive(header);
            for (long i = 0; ; i++) {
                deadline.check();
                int n = in.readInt();
                if (n < 16 || n > BLOCK + 16) throw new IOException("Invalid chunk");
                byte[] blob = in.readNBytes(n);
                if (blob.length != n) throw new EOFException();
                byte[] data = block(false, derived, header, i, blob);
                if (data.length == 0) {
                    if (i == 0 || in.read() != -1) throw new IOException("Invalid trailer");
                    return;
                }
                for (int offset = 0; offset < data.length; offset += 16384) {
                    out.write(data, offset, Math.min(16384, data.length - offset));
                    deadline.progress();
                }
            }
        }
    }

    private List<String> command(String tool) throws Exception {
        Path cnf = Filesafe.privatePath(Path.of(env("BACKUP_CNF"))),
                socket = Path.of(env("BACKUP_SOCKET"));
        if (cnf.startsWith(folder) || !socket.isAbsolute() || !Files.exists(socket))
            throw new IOException("Invalid DB config");
        return new ArrayList<>(
                List.of(
                        "/usr/local/mysql/bin/" + tool,
                        "--defaults-file=" + cnf,
                        "--no-login-paths",
                        "--protocol=SOCKET",
                        "--socket=" + socket,
                        "--default-character-set=utf8mb4"));
    }

    private static Process run(List<String> cmd) throws IOException {
        var builder = new ProcessBuilder(cmd).redirectError(ProcessBuilder.Redirect.DISCARD);
        builder.environment()
                .keySet()
                .removeIf(
                        k ->
                                k.startsWith("MYSQL_")
                                        || k.startsWith("FACE_")
                                        || k.startsWith("REG_"));
        return builder.start();
    }

    private void snapshot() throws Exception {
        int keep = Integer.parseInt(System.getenv().getOrDefault("BACKUP_KEEP", "7"));
        String db = System.getenv().getOrDefault("BACKUP_DB", "employee_access_db");
        if (keep < 2 || !db.matches("[A-Za-z][A-Za-z0-9_]{0,63}"))
            throw new IllegalArgumentException();
        var cmd = command("mysqldump");
        cmd.addAll(
                List.of(
                        "--single-transaction",
                        "--quick",
                        "--hex-blob",
                        "--no-tablespaces",
                        "--set-gtid-purged=OFF",
                        "--skip-triggers",
                        "--no-create-info",
                        "--skip-add-locks",
                        "--skip-disable-keys",
                        "--complete-insert",
                        db));
        var tables = Pattern.compile("CREATE TABLE IF NOT EXISTS ([a-z_]+)").matcher(base + extra);
        while (tables.find()) cmd.add(tables.group(1));
        String name =
                "fracs-"
                        + DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmssSSSSSS'Z'")
                                .format(OffsetDateTime.now(ZoneOffset.UTC))
                        + ".enc";
        Path tmp = Files.createTempFile(folder, ".backup", ".tmp");
        try {
            deadline.check();
            deadline.execute(launcher.start(cmd), proc -> {
                try (var out = new FileOutputStream(tmp.toFile());
                        var input = deadline.track(proc.getInputStream())) {
                    encrypt(input, out);
                    out.getFD().sync();
                }
            });
            verify(tmp, OutputStream.nullOutputStream());
            deadline.check();
            Files.createLink(folder.resolve(name), tmp);
        } finally {
            Files.deleteIfExists(tmp);
        }
        rotate(name, keep);
        System.out.println(name);
    }

    void rotate(String name, int keep) throws Exception {
        List<Path> archives;
        try (var files = Files.list(folder)) {
            archives = files.filter(f -> Files.isRegularFile(f, LinkOption.NOFOLLOW_LINKS))
                    .filter(f -> f.getFileName().toString().matches("fracs-[0-9]{8}T[0-9]{12}Z[.]enc"))
                    .filter(f -> f.getFileName().toString().compareTo(name) <= 0)
                    .sorted(Comparator.reverseOrder())
                    .toList();
        }
        if (archives.size() <= keep) return;
        // Stop before deleting anything if the retained set is no longer recoverable.
        for (Path retained : archives.subList(0, keep)) {
            verify(retained, OutputStream.nullOutputStream());
        }
        for (Path old : archives.subList(keep, archives.size())) {
            deadline.check();
            Files.delete(old);
        }
    }

    private void restore(Path file, String target) throws Exception {
        if (!target.matches("fracs_recovery_[a-z0-9_]{1,40}")) throw new IllegalArgumentException();
        int i = base.lastIndexOf("DELIMITER //"), j = extra.indexOf("DELIMITER //");
        if (i < 0 || j < 0 || !guard.contains("CREATE TRIGGER IF NOT EXISTS require_api_identity"))
            throw new IOException();
        var mysql = command("mysql");
        mysql.addAll(List.of("--binary-mode", "--skip-force", "--local-infile=0"));
        deadline.check();
        deadline.execute(launcher.start(mysql), proc -> {
            try (var out = proc.getOutputStream()) {
                out.write(
                        ("CREATE DATABASE "
                                        + target
                                        + " CHARACTER SET utf8mb4;\nUSE "
                                        + target
                                        + ";\n"
                                        + base.substring(0, i)
                                        + extra.substring(0, j)
                                        + "\n")
                                .getBytes(UTF_8));
                verify(file, out);
                out.write(
                        ("\n"
                                        + base.substring(i)
                                        + "\n"
                                        + extra.substring(j)
                                        + "\n"
                                        + guard
                                        + "\nUPDATE employee_access SET access_enabled=0;\n")
                                .getBytes(UTF_8));
            }
            deadline.progress();
        });
        System.out.println("격리 복구 완료 · 출입 및 등록 차단");
    }

    public static void main(String[] args) {
        Code code = switch (args.length == 0 ? "" : args[0]) {
            case "restore" -> Code.RESTORE;
            case "verify" -> Code.VERIFY_ARCHIVE;
            case "schedule" -> Code.BACKUP_SCHEDULE;
            default -> Code.BACKUP;
        };
        Events.cli(code, () -> {
            if (args.length == 0) throw new IllegalArgumentException();
            var backup = new Backup(new BackupDeadline(code == Code.RESTORE), Backup::run);
            backup.execute(args);
            Events.info(code);
        });
    }

    void execute(String... args) throws Exception {
        if (args[0].equals("schedule")) {
            command("mysqldump");
            var env = new HashMap<String, String>();
            for (String k :
                    List.of(
                            "BACKUP_DIR",
                            "BACKUP_KEY",
                            "BACKUP_CNF",
                            "BACKUP_SOCKET",
                            "BACKUP_DB",
                            "BACKUP_KEEP",
                            "FRACS_LOG_DIR",
                            "BACKUP_TIMEOUT_SECONDS",
                            "BACKUP_IDLE_SECONDS",
                            "BACKUP_GRACE_SECONDS"))
                if (System.getenv(k) != null) env.put(k, System.getenv(k));
            var job = LaunchJobs.job("kr.fracs.backup", "ops.Backup", env, "backup");
            job.put("StartCalendarInterval", Map.of("Hour", 2, "Minute", 0));
            String logs = System.getProperty("user.home") + "/Library/Logs/fracs-backup";
            job.put("StandardOutPath", logs + ".log");
            job.put("StandardErrorPath", logs + ".error.log");
            System.out.print(LaunchJobs.plist(job));
            return;
        }
        try (var channel =
                        FileChannel.open(
                                folder.resolve(".backup.lock"),
                                StandardOpenOption.CREATE,
                                StandardOpenOption.WRITE,
                                LinkOption.NOFOLLOW_LINKS);
                var lock = channel.tryLock()) {
            if (lock == null) throw new IOException("Backup busy");
            if (args[0].equals("backup")) {
                snapshot();
                return;
            }
            if (!Set.of("verify", "restore").contains(args[0]))
                throw new IllegalArgumentException();
            Path file = folder.resolve(args[1]);
            if (!folder.equals(file.getParent())
                    || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS))
                throw new IOException();
            verify(file, OutputStream.nullOutputStream());
            System.out.println("백업 무결성 확인 완료");
            if (args[0].equals("restore")) restore(file, args[2]);
        }
    }
}
