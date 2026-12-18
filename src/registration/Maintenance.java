package registration;

import util.Events;
import util.Events.Code;

import face.*;

import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.*;
import java.util.*;

public final class Maintenance {
    private static Registry open() throws Exception {
        return new Registry(
                new Registry.Account(
                        Filesafe.env("FACE_REGISTRY_USER"),
                        Path.of(Filesafe.env("FACE_REGISTRY_PASSWORD_FILE"))));
    }

    private static void init() throws Exception {
        Path key = Filesafe.localKey();
        if (!key.isAbsolute() || key.normalize().startsWith(Filesafe.ROOT.getParent()))
            throw new SecurityException();
        try (var files = Files.newDirectoryStream(Filesafe.DATA, "*.face")) {
            if (files.iterator().hasNext()) throw new SecurityException("Restore original key");
        }
        Files.createDirectories(
                key.getParent(),
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        if (key.getParent().toRealPath().startsWith(Filesafe.ROOT.getParent().toRealPath()))
            throw new SecurityException();
        Files.createFile(
                key,
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        Files.write(key, Filesafe.random(32), StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
    }

    private static void restore(Vision vision, String only) throws Exception {
        try (var db = open()) {
            for (String emp : only == null ? db.rows.keySet() : Set.of(only)) {
                if (!db.rows.containsKey(emp) || !db.rows.get(emp).branch().equals(db.branch)) {
                    if (only != null) throw new SecurityException();
                    continue;
                }
                var target = Filesafe.photo(emp);
                byte[] jpeg = db.photo(emp);
                if (Files.exists(target)) {
                    if (only != null || !MessageDigest.isEqual(Filesafe.decrypt(emp), jpeg))
                        throw new SecurityException();
                    continue;
                }
                vision.reference(jpeg);
                Filesafe.publish(
                        emp,
                        jpeg,
                        () -> {
                            Transport.requireAdmin();
                            if (!MessageDigest.isEqual(jpeg, db.photo(emp)))
                                throw new SecurityException();
                        });
            }
        }
    }

    private static void sync(Vision vision, boolean migrate, boolean remove) throws Exception {
        try (var files = Files.newDirectoryStream(Filesafe.DATA, migrate ? "*.jpg" : "*.face")) {
            for (var path : files) {
                String name = path.getFileName().toString(),
                        emp = name.substring(0, name.lastIndexOf('.'));
                Path target = Filesafe.photo(emp);
                byte[] jpeg = migrate ? Filesafe.read(path, Filesafe.LIMIT) : Filesafe.decrypt(emp);
                if (Files.exists(target) && !MessageDigest.isEqual(jpeg, Filesafe.decrypt(emp)))
                    throw new SecurityException();
                var v = vision.reference(jpeg);
                try (var db = open()) {
                    if (db.rows.containsKey(emp)) {
                        if (!db.rows.get(emp).branch().equals(db.branch)
                                || !MessageDigest.isEqual(db.photo(emp), jpeg))
                            throw new SecurityException();
                    } else {
                        var info = db.employee(emp, false);
                        var matches = db.compare(v);
                        int i = 0;
                        for (var match : matches) {
                            if (migrate
                                    || match.score() >= Vision.MATCH
                                    || !Enroll.review(
                                            emp,
                                            jpeg,
                                            match.candidate(),
                                            match.site(),
                                            match.score(),
                                            db.photo(match.candidate()),
                                            ++i,
                                            matches.size()))
                                throw new SecurityException("Duplicate review required");
                        }
                        if (!MessageDigest.isEqual(
                                jpeg,
                                migrate
                                        ? Filesafe.read(path, Filesafe.LIMIT)
                                        : Filesafe.decrypt(emp))) throw new SecurityException();
                        db.commit(info, jpeg, v, matches, false);
                    }
                }
                if (migrate && !Files.exists(target))
                    Filesafe.publish(emp, jpeg, Transport::requireAdmin);
                if (migrate && remove) {
                    Transport.requireAdmin();
                    if (!MessageDigest.isEqual(jpeg, Filesafe.decrypt(emp))
                            || !MessageDigest.isEqual(jpeg, Filesafe.read(path, Filesafe.LIMIT)))
                        throw new SecurityException();
                    Files.delete(path);
                }
            }
        }
    }

    public static void main(String[] args) {
        Events.cli(Code.MAINTENANCE, () -> runCommand(args));
    }

    private static void runCommand(String[] args) throws Exception {
        Transport.requireAdmin();
        Files.createDirectories(Filesafe.DATA);
        try (var channel = Enroll.lockFile();
                var lock = channel.tryLock()) {
            if (lock == null || args.length == 0) throw new IllegalArgumentException();
            if (args[0].equals("init-key")) init();
            else if (args[0].equals("audit")) {
                try (var db = open()) {
                    var previous = new TreeMap<String, float[]>();
                    for (String id : db.rows.keySet()) {
                        float[] v = db.vector(id);
                        for (var old : previous.entrySet()) {
                            double score = Vision.dot(v, old.getValue());
                            if (score >= Vision.REVIEW)
                                System.out.printf("%s %s %.4f%n", id, old.getKey(), score);
                        }
                        previous.put(id, v);
                    }
                }
                return;
            } else {
                Filesafe.key(Filesafe.localKey());
                if (!args[0].equals("check-key"))
                    try (var vision = new Vision()) {
                        switch (args[0]) {
                            case "sync" -> sync(vision, false, false);
                            case "migrate" ->
                                    sync(
                                            vision,
                                            true,
                                            List.of(args).contains("--remove-originals"));
                            case "restore" -> restore(vision, args[args.length - 1]);
                            case "restore-missing" -> restore(vision, null);
                            default -> throw new IllegalArgumentException("Unknown action");
                        }
                    }
            }
        }
        System.out.println("Completed");
    }
}
