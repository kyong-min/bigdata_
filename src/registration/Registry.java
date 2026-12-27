package registration;

import static registration.Transport.JSON;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.google.gson.*;

import face.*;

import util.AuthInput;
import util.MySqlTls;

import java.nio.*;
import java.nio.file.*;
import java.sql.*;
import java.util.*;

final class Registry implements AutoCloseable {
    record Account(String user, Path password) {}

    record Row(String branch, String uid, byte[] vector) {}

    record Match(String candidate, String site, double score) {}

    final Connection db;
    final String branch;
    final Map<String, Row> rows = new TreeMap<>();
    private final byte[] key;

    static Map<String, Account> accounts() throws Exception {
        var map = new HashMap<String, Account>();
        var file = Filesafe.privatePath(Path.of(Filesafe.env("REG_API_ACCOUNTS")));
        var data =
                JsonParser.parseString(new String(Filesafe.read(file, 262144), UTF_8))
                        .getAsJsonObject();
        for (var entry : data.entrySet()) {
            var fields = entry.getValue().getAsJsonArray();
            String user = fields.get(0).getAsString();
            if (!entry.getKey().matches("[0-9a-f]{64}")
                    || !user.matches("api_[A-Za-z0-9_]{1,28}")
                    || fields.size() != 2) throw new SecurityException();
            map.put(entry.getKey(), new Account(user, Path.of(fields.get(1).getAsString())));
        }
        if (map.isEmpty()) throw new SecurityException();
        return map;
    }

    private static Connection connect(Account account) throws Exception {
        var env = System.getenv();
        String host = Filesafe.env("FACE_REGISTRY_HOST"),
                name = env.getOrDefault("FACE_REGISTRY_DB", "employee_access_db");
        int port = Integer.parseInt(env.getOrDefault("FACE_REGISTRY_PORT", "3306"));
        if (!name.matches("[A-Za-z0-9_]+") || !host.matches("[A-Za-z0-9.-]+"))
            throw new IllegalArgumentException();
        var props = new Properties();
        props.setProperty("user", account.user);
        String password =
                new String(Filesafe.read(Filesafe.privatePath(account.password), 4096), UTF_8)
                        .stripTrailing();
        if (password.isEmpty()) throw new SecurityException();
        props.setProperty("password", password);
        props.setProperty("connectTimeout", "5000");
        props.setProperty("socketTimeout", "15000");
        String url = "jdbc:mysql://" + host + ":" + port + "/" + name;
        try (var tls = new MySqlTls()) {
            tls.configure(url, env.get("FACE_REGISTRY_CA"), props);
            return DriverManager.getConnection(url, props);
        }
    }

    Registry(Account account) throws Exception {
        Transport.requireAdmin();
        key = Filesafe.key(Path.of(Filesafe.env("FACE_REGISTRY_KEY_FILE")));
        db = connect(account);
        try (var query = db.createStatement()) {
            try (var r =
                    query.executeQuery(
                            "SELECT branch FROM face_registrar WHERE"
                                + " login_name=SUBSTRING_INDEX(USER(),'@',1) AND enabled=1")) {
                if (!r.next() || !AuthInput.isValidEmployeeId(branch = r.getString(1)))
                    throw new SecurityException();
            }
            try (var r =
                    query.executeQuery(
                            "SELECT emp_id,branch,enrollment_id,encrypted_vector FROM"
                                + " face_registry")) {
                while (r.next()) {
                    if (!AuthInput.isValidEmployeeId(r.getString(1))
                            || !AuthInput.isValidEmployeeId(r.getString(2)))
                        throw new SecurityException();
                    rows.put(
                            r.getString(1), new Row(r.getString(2), r.getString(3), r.getBytes(4)));
                }
            }
        } catch (Exception e) {
            db.close();
            throw e;
        }
    }

    public void close() throws SQLException {
        db.close();
    }

    List<String> employee(String id, boolean lock) throws SQLException {
        try (var q =
                db.prepareStatement(
                        """
                        SELECT e.emp_id,e.name,COALESCE(e.department,''),USER()
                        FROM employinfo e JOIN employee_access a ON a.emp_id=e.emp_id
                        WHERE e.emp_id=? AND a.employment_status='ACTIVE'
                        """
                                + (lock ? " FOR SHARE" : ""))) {
            q.setString(1, id);
            try (var r = q.executeQuery()) {
                if (!r.next() || !id.equals(r.getString(1)) || r.getString(2).isBlank())
                    throw new SecurityException();
                return List.of(id, r.getString(2), r.getString(3), r.getString(4), branch);
            }
        }
    }

    Set<String> snapshot() {
        var ids = new HashSet<String>();
        for (var row : rows.values()) ids.add(row.uid);
        return ids;
    }

    private byte[] crypt(
            String emp, String site, String uid, String kind, byte[] blob, boolean seal)
            throws Exception {
        return Filesafe.crypt(
                seal,
                key,
                JSON.toJson(List.of("SFace-v1", emp, site, uid, kind)).getBytes(UTF_8),
                blob);
    }

    byte[] photo(String emp) throws Exception {
        Row row = rows.get(emp);
        try (var q =
                db.prepareStatement(
                        "SELECT encrypted_photo FROM face_registry WHERE enrollment_id=?")) {
            q.setString(1, row.uid);
            try (var r = q.executeQuery()) {
                if (!r.next()) throw new SecurityException();
                return crypt(emp, row.branch, row.uid, "photo", r.getBytes(1), false);
            }
        }
    }

    float[] vector(String emp) throws Exception {
        var row = rows.get(emp);
        byte[] data = crypt(emp, row.branch, row.uid, "vector", row.vector, false);
        float[] v = new float[128];
        if (data.length != 512) throw new SecurityException();
        ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(v);
        if (!(Math.abs(Vision.dot(v, v) - 1) < .001)) throw new SecurityException();
        return v;
    }

    List<Match> compare(float[] v) throws Exception {
        return compare(Templates.single(v));
    }

    // Stream one encrypted profile at a time, retaining only the validated vectors.
    Map<String, Templates> profiles() throws Exception {
        var profiles = new TreeMap<String, Templates>();
        try (var query = db.createStatement(ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_READ_ONLY)) {
            query.setFetchSize(Integer.MIN_VALUE);
            try (var r = query.executeQuery("SELECT emp_id,enrollment_id,encrypted_photo FROM face_registry")) {
                while (r.next()) {
                    String emp = r.getString(1);
                    var row = rows.get(emp);
                    if (row == null || !row.uid.equals(r.getString(2))) throw new SecurityException();
                    var data = crypt(emp, row.branch, row.uid, "photo", r.getBytes(3), false);
                    profiles.put(emp, Templates.read(data, vector(emp)));
                }
            }
        }
        if (!profiles.keySet().equals(rows.keySet())) throw new SecurityException();
        return profiles;
    }

    List<Match> compare(Templates candidate) throws Exception {
        var matches = new ArrayList<Match>();
        for (var entry : profiles().entrySet()) {
            String emp = entry.getKey();
            double score = candidate.duplicateScore(entry.getValue());
            if (score >= Vision.REVIEW)
                matches.add(new Match(emp, rows.get(emp).branch, Math.min(1, score)));
        }
        matches.sort(Comparator.comparingDouble(Match::score).reversed());
        return matches;
    }

    void commit(List<String> info, byte[] jpeg, float[] v, List<Match> matches, boolean live)
            throws Exception {
        if (matches.stream().anyMatch(m -> m.score >= Vision.MATCH)) throw new SecurityException();
        String emp = info.getFirst(), uid = UUID.randomUUID().toString();
        try (var lock = db.createStatement()) {
            try (var r = lock.executeQuery("SELECT GET_LOCK('fracs.enrollment.v1',5)")) {
                if (!r.next() || r.getInt(1) != 1) throw new SQLException("busy");
            }
            Exception primary = null;
            try {
                db.setAutoCommit(false);
                var ids = new HashSet<String>();
                try (var r =
                        lock.executeQuery("SELECT enrollment_id FROM face_registry FOR SHARE")) {
                    while (r.next()) ids.add(r.getString(1));
                }
                Transport.requireAdmin();
                if (!ids.equals(snapshot()) || !employee(emp, true).equals(info))
                    throw new SecurityException();
                try (var q = db.prepareStatement("SET @fracs_verified_id=?")) {
                    q.setString(1, live ? uid : null);
                    q.execute();
                }
                var vector = ByteBuffer.allocate(512).order(ByteOrder.LITTLE_ENDIAN);
                vector.asFloatBuffer().put(v);
                try (var q =
                        db.prepareStatement(
                                """
                                INSERT INTO face_registry(emp_id,branch,enrollment_id,encrypted_vector,encrypted_photo,approvals)
                                VALUES (?,?,?,?,?,?)
                                """)) {
                    q.setString(1, emp);
                    q.setString(2, branch);
                    q.setString(3, uid);
                    q.setBytes(4, crypt(emp, branch, uid, "vector", vector.array(), true));
                    q.setBytes(5, crypt(emp, branch, uid, "photo", jpeg, true));
                    q.setString(6, JSON.toJson(matches));
                    q.executeUpdate();
                }
                for (String table : List.of("face_review_history", "face_enrollment_history")) {
                    try (var q =
                            db.prepareStatement(
                                    "SELECT COUNT(*) FROM " + table + " WHERE enrollment_id=?")) {
                        q.setString(1, uid);
                        try (var r = q.executeQuery()) {
                            if (!r.next()
                                    || r.getInt(1)
                                            != (table.equals("face_review_history")
                                                    ? matches.size()
                                                    : 1)) throw new SQLException("Audit failure");
                        }
                    }
                }
                db.commit();
                db.setAutoCommit(true);
            } catch (Exception e) {
                primary = e;
                try {
                    db.rollback();
                } catch (SQLException rollback) {
                    e.addSuppressed(rollback);
                }
                throw e;
            } finally {
                try {
                    lock.execute("SELECT RELEASE_LOCK('fracs.enrollment.v1')");
                } catch (SQLException release) {
                    if (primary == null) throw release;
                    primary.addSuppressed(release);
                }
            }
        }
    }
}
