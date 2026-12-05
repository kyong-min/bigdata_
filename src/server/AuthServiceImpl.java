package server;

import interface_.AuthService;
import util.DBUtil;
import util.LockoutManager;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.rmi.RemoteException;
import java.rmi.server.UnicastRemoteObject;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

public class AuthServiceImpl extends UnicastRemoteObject implements AuthService {
    private static final long serialVersionUID = 1L;
    private static final Logger LOGGER = Logger.getLogger(AuthServiceImpl.class.getName());
    private static final int MAX_IMAGE_BYTES = 5 * 1024 * 1024;
    private static final int MATCH_TIMEOUT_SECONDS = 15;
    private final Semaphore matchSlots = new Semaphore(4);
    private final LockoutManager lockouts = new LockoutManager();
    private final String python = System.getenv().getOrDefault("FACE_PYTHON", "python");
    private final Path script = Path.of("fracs", "auth_face.py").toAbsolutePath();

    public AuthServiceImpl() throws RemoteException {
        super();
    }

    @Override
    public boolean authenticateFace(String employeeId, byte[] faceImage) throws RemoteException {
        if (employeeId == null || !employeeId.matches("[A-Za-z0-9_-]{1,20}")
                || faceImage == null || faceImage.length == 0 || faceImage.length > MAX_IMAGE_BYTES
                || !isJpeg(faceImage)) {
            return false;
        }
        if (lockouts.isLocked(employeeId)) {
            return false;
        }
        try {
            if (!matchSlots.tryAcquire(2, TimeUnit.SECONDS)) {
                throw new RemoteException("Face verification is busy. Try again later.");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RemoteException("Face verification was interrupted.");
        }

        try {
            String registeredId = findEmployee(employeeId);
            if (registeredId == null) {
                return false;
            }
            boolean matched = matchFace(registeredId, faceImage);
            if (matched) {
                lockouts.recordSuccess(employeeId);
            } else {
                lockouts.recordFailure(employeeId);
            }
            recordAccess(registeredId, matched);
            return matched;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RemoteException("Face verification was interrupted.");
        } catch (IOException | SQLException e) {
            LOGGER.log(Level.SEVERE, "Face verification or access recording failed", e);
            throw new RemoteException("Face verification or access recording failed.");
        } finally {
            matchSlots.release();
        }
    }

    @Override
    public List<String> getRecentAccess(String employeeId, int limit) throws RemoteException {
        if (employeeId == null || !employeeId.matches("[A-Za-z0-9_-]{1,20}")) {
            throw new RemoteException("Invalid employee ID.");
        }
        if (limit <= 0 || limit > 100) {
            throw new RemoteException("Limit must be between 1 and 100.");
        }
        String sql = "SELECT access_time, access_result FROM accesslog "
                   + "WHERE emp_id = ? ORDER BY access_time DESC LIMIT ?";
        try (Connection conn = DBUtil.getConnection();
             PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setQueryTimeout(5);
            stmt.setString(1, employeeId);
            stmt.setInt(2, limit);
            try (ResultSet rs = stmt.executeQuery()) {
                List<String> records = new ArrayList<>();
                while (rs.next()) {
                    records.add(rs.getString("access_time") + "  " + rs.getString("access_result"));
                }
                return records;
            }
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, "Access log query failed", e);
            throw new RemoteException("Access log query failed.");
        }
    }

    private static boolean isJpeg(byte[] data) {
        return data.length >= 3
            && (data[0] & 0xFF) == 0xFF
            && (data[1] & 0xFF) == 0xD8
            && (data[2] & 0xFF) == 0xFF;
    }

    private String findEmployee(String employeeId) throws SQLException {
        String sql = "SELECT emp_id FROM employinfo WHERE emp_id = ?";
        try (Connection conn = DBUtil.getConnection();
             PreparedStatement statement = conn.prepareStatement(sql)) {
            statement.setQueryTimeout(5);
            statement.setString(1, employeeId);
            try (ResultSet rows = statement.executeQuery()) {
                return rows.next() ? rows.getString("emp_id") : null;
            }
        }
    }

    private boolean matchFace(String employeeId, byte[] faceImage)
            throws IOException, InterruptedException {
        Path image = Files.createTempFile("face-verification-", ".jpg");
        Process process = null;
        try {
            Files.write(image, faceImage);
            process = new ProcessBuilder(python, script.toString(), image.toString(), employeeId)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.INHERIT)
                    .start();
            if (!process.waitFor(MATCH_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                throw new IOException("Face matcher timed out.");
            }
            int status = process.exitValue();
            if (status == 0 || status == 3) {
                return status == 0;
            }
            throw new IOException("Face matcher failed with exit status " + status);
        } finally {
            try {
                if (process != null && process.isAlive()) {
                    process.destroyForcibly();
                    process.waitFor(2, TimeUnit.SECONDS);
                }
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            } finally {
                Files.deleteIfExists(image);
            }
        }
    }

    private void recordAccess(String employeeId, boolean matched) throws SQLException {
        String sql = "INSERT INTO accesslog (emp_id, access_result) VALUES (?, ?)";
        try (Connection conn = DBUtil.getConnection();
             PreparedStatement statement = conn.prepareStatement(sql)) {
            statement.setQueryTimeout(5);
            statement.setString(1, employeeId);
            statement.setString(2, matched ? "success" : "fail");
            statement.executeUpdate();
        }
    }
}
