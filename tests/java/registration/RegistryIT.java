package registration;

import face.*;

import org.opencv.core.*;
import org.opencv.imgcodecs.Imgcodecs;
import org.opencv.imgproc.Imgproc;

import java.nio.file.*;
import java.sql.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.ZipFile;

public final class RegistryIT {
    private static byte[] photo(int id, int frame) throws Exception {
        try (var archive = new ZipFile("output/att_faces.zip")) {
            Mat mat =
                    Vision.decode(
                            archive.getInputStream(
                                            archive.getEntry("s" + id + "/" + frame + ".pgm"))
                                    .readAllBytes());
            MatOfByte bytes = new MatOfByte();
            try {
                Imgproc.resize(mat, mat, new Size(200, 200));
                Imgcodecs.imencode(".jpg", mat, bytes);
                return bytes.toArray();
            } finally {
                mat.release();
                bytes.release();
            }
        }
    }

    private static Registry open(String user) throws Exception {
        return new Registry(
                new Registry.Account(user, Path.of(System.getenv("FACE_REGISTRY_PASSWORD_FILE"))));
    }

    static void check(boolean ok) {
        if (!ok) throw new AssertionError();
    }

    interface Action {
        void run() throws Exception;
    }

    static void deny(Class<?> type, Action action) throws Exception {
        try {
            action.run();
        } catch (Exception ex) {
            if (type.isInstance(ex)) return;
            throw ex;
        }
        throw new AssertionError("Expected failure");
    }

    static void guard() {
        check(
                "fracs_registry_test".equals(System.getenv("FACE_REGISTRY_DB"))
                        && "127.0.0.1".equals(System.getenv("FACE_REGISTRY_HOST")));
    }

    public static void main(String[] args) throws Exception {
        guard();
        try (var v = new Vision()) {
            var a = photo(20, 1);
            var b = photo(1, 1);
            var va = v.reference(a);
            try (var db = open("east")) {
                var info = db.employee("A", false);
                deny(SecurityException.class, () -> db.employee("a", false));
                deny(SecurityException.class, () -> db.employee("missing", false));
                deny(SQLException.class, () -> db.commit(info, a, va, List.of(), false));
                var stale = new ArrayList<>(info);
                stale.set(1, "changed");
                deny(SecurityException.class, () -> db.commit(stale, a, va, List.of(), true));
                db.commit(info, a, va, List.of(), true);
            }
            try (var delayed = open("east");
                    var west = open("west")) {
                check(Arrays.equals(west.photo("A"), a));
                check(west.compare(Templates.single(v.reference(photo(20, 2)))).getFirst().score() >= Vision.MATCH);
                west.commit(west.employee("B", false), b, v.reference(b), List.of(), false);
                deny(
                        SecurityException.class,
                        () ->
                                delayed.commit(
                                        delayed.employee("C", false),
                                        b,
                                        v.reference(b),
                                        List.of(),
                                        true));
            }
            try (var db = open("west")) {
                byte[] jpg = photo(2, 7);
                var vec = v.reference(jpg);
                var matches = db.compare(Templates.single(vec));
                check(
                        matches.size() == 1
                                && matches.getFirst().candidate().equals("A")
                                && matches.getFirst().score() < Vision.MATCH);
                db.commit(db.employee("C", false), jpg, vec, matches, true);
                try (var next = open("west")) {
                    deny(
                            SQLException.class,
                            () -> next.commit(next.employee("D", false), jpg, vec, matches, true));
                }
                try (var query = db.db.createStatement()) {
                    deny(
                            SQLException.class,
                            () -> query.execute("DELETE FROM face_review_history"));
                    query.execute("CALL manage_employee_access('C','RESIGNED','test')");
                }
            }
            try (var db = open("west")) {
                check(!db.rows.containsKey("C") && !db.rows.containsKey("D"));
            }
            var barrier = new CyclicBarrier(2);
            byte[] jpg = photo(5, 1);
            var vec = v.reference(jpg);
            try (var pool = Executors.newFixedThreadPool(2)) {
                var jobs = new ArrayList<Future<Integer>>();
                for (String id : List.of("D", "E"))
                    jobs.add(
                            pool.submit(
                                    () -> {
                                        try (var db = open("west")) {
                                            barrier.await(8, TimeUnit.SECONDS);
                                            db.commit(
                                                    db.employee(id, false),
                                                    jpg,
                                                    vec,
                                                    List.of(),
                                                    false);
                                            return 1;
                                        } catch (SecurityException expected) {
                                            return 0;
                                        }
                                    }));
                check(jobs.get(0).get() + jobs.get(1).get() == 1);
            }
            System.out.println(
                    "PASS JDBC HR, import permission, ORL, duplicate review, rollback, retirement"
                        + " and concurrent writers");
        }
    }

    // Compiled only on the test classpath. No fixture command exists on the production API.
    public static class Fixture {
        public static void main(String[] args) throws Exception {
            guard();
            Vision vision = new Vision();
            var account = Registry.accounts().values().iterator().next();
            byte[] fresh = null;
            try (var db = new Registry(account)) {
                for (int i = 6; i < 40; i++) {
                    var candidate = photo(i, 1);
                    Templates templates;
                    try {
                        templates = Templates.triple(vision.reference(candidate),
                                vision.reference(photo(i, 2)), vision.reference(photo(i, 3)));
                    } catch (IllegalArgumentException inconsistent) {
                        continue;
                    }
                    if (db.compare(templates).isEmpty()) {
                        fresh = templates.encode(candidate);
                        break;
                    }
                }
            }
            byte[] example = Objects.requireNonNull(fresh);
            new RegistrationServer(
                            vision,
                            (poses, body) -> {
                                if (Arrays.equals(body, "duplicate".getBytes()))
                                    return photo(20, 1);
                                if (Arrays.equals(body, "fixture".getBytes())) return example;
                                throw new IllegalArgumentException();
                            })
                    .start();
        }
    }
}
