package server;

import interface_.AuthService;
import util.AuthInput;
import util.LockoutManager;

import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.ObjectInputFilter;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeoutException;
import java.nio.file.Path;
import java.rmi.RemoteException;
import java.sql.SQLException;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

final class AuthServiceImpl implements AuthService {
    private static final Logger LOGGER = Logger.getLogger(AuthServiceImpl.class.getName());
    private static final int MATCH_TIMEOUT_SECONDS = 15;
    private final AccessRepository repository;
    private final Semaphore matchSlots = new Semaphore(4);
    private final Set<String> activeEmployees = ConcurrentHashMap.newKeySet();
    private final LockoutManager lockouts = new LockoutManager();
    private final String python = pythonExecutable();

    private static String pythonExecutable() {
        String configured = System.getenv("FACE_PYTHON");
        if (configured != null && !configured.isBlank()) return configured;
        Path local = Path.of(".venv", java.io.File.separatorChar == '\\' ? "Scripts/python.exe" : "bin/python");
        return java.nio.file.Files.isExecutable(local) ? local.toAbsolutePath().toString() : "python";
    }

    private final Path script = Path.of("fracs", "auth_face.py").toAbsolutePath();

    AuthServiceImpl(AccessRepository repository) {
        this.repository = repository;
    }

    private final Challenges challenges = new Challenges(System::nanoTime);

    @Override
    public String beginChallenge(String employeeId) {
        return challenges.issue(employeeId);
    }

    @Override
    public boolean verifyChallenge(String token, byte[] faceImage) throws RemoteException {
        var attempt = challenges.take(token);
        if (attempt == null) return false;
        String employeeId = attempt.employee();
        if (!AuthInput.isValidEmployeeId(employeeId)
                || faceImage == null || !AuthInput.isValidImageSize(faceImage.length)) {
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
            if (!validSequence(faceImage)) {
                return false;
            }
            String registeredId = repository.findEmployee(employeeId);
            if (registeredId == null) {
                return false;
            }
            if (!activeEmployees.add(registeredId)) {
                throw new RemoteException("Face verification is already in progress for this employee.");
            }
            try {
                if (lockouts.isLocked(registeredId)) {
                    return false;
                }
                boolean matched = matchFace(registeredId, faceImage, attempt.poses());
                if (!matched) {
                    lockouts.recordFailure(registeredId);
                }
                repository.recordAccess(registeredId, matched);
                if (matched) {
                    lockouts.recordSuccess(registeredId);
                }
                return matched;
            } finally {
                activeEmployees.remove(registeredId);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RemoteException("Face verification was interrupted.");
        } catch (RemoteException e) {
            throw e;
        } catch (IOException | SQLException e) {
            LOGGER.log(Level.SEVERE, "Face verification or access recording failed", e);
            throw new RemoteException("Face verification or access recording failed.");
        } finally {
            matchSlots.release();
        }
    }

    static ObjectInputFilter.Status filterInput(ObjectInputFilter.FilterInfo info) {
        if (info.depth() > 2 || info.references() > 8 || info.arrayLength() > MAX_IMAGE_BYTES) {
            return ObjectInputFilter.Status.REJECTED;
        }
        Class<?> type = info.serialClass();
        if (type == null) {
            return ObjectInputFilter.Status.UNDECIDED;
        }
        return type == byte[].class ? ObjectInputFilter.Status.ALLOWED : ObjectInputFilter.Status.REJECTED;
    }

    private static boolean validSequence(byte[] packet) {
        var bytes = java.nio.ByteBuffer.wrap(packet);
        for (int i = 0; i < FRAMES; i++) {
            if (bytes.remaining() < 4) return false;
            int size = bytes.getInt();
            if (size <= 0 || size > bytes.remaining()) return false;
            byte[] jpeg = new byte[size];
            bytes.get(jpeg);
            if (!isBoundedJpeg(jpeg)) return false;
        }
        return !bytes.hasRemaining();
    }

    private static boolean isBoundedJpeg(byte[] data) {
        if (data.length < 3 || (data[0] & 0xFF) != 0xFF
                || (data[1] & 0xFF) != 0xD8 || (data[2] & 0xFF) != 0xFF) {
            return false;
        }
        var reader = ImageIO.getImageReadersByFormatName("JPEG").next();
        try (var stream = new MemoryCacheImageInputStream(new ByteArrayInputStream(data))) {
            reader.setInput(stream, true, true);
            int width = reader.getWidth(0);
            int height = reader.getHeight(0);
            return width > 0 && height > 0 && width <= MAX_IMAGE_DIMENSION && height <= MAX_IMAGE_DIMENSION;
        } catch (IOException e) {
            return false;
        } finally {
            reader.dispose();
        }
    }

    private boolean matchFace(String employeeId, byte[] faceImage, String poses)
            throws IOException, InterruptedException {
        ProcessBuilder matcher = new ProcessBuilder(python, script.toString(), "--live", employeeId, poses)
                .redirectError(ProcessBuilder.Redirect.DISCARD);
        matcher.environment().keySet().removeIf(key -> key.startsWith("EMPLOYEE_DB_"));
        matcher.environment().put("OPENCV_IO_MAX_IMAGE_WIDTH", Integer.toString(MAX_IMAGE_DIMENSION));
        matcher.environment().put("OPENCV_IO_MAX_IMAGE_HEIGHT", Integer.toString(MAX_IMAGE_DIMENSION));
        Process process = matcher.start();
        try {
            // Include pipe I/O in the deadline, even if the child never reads stdin.
            FutureTask<Boolean> exchange = new FutureTask<>(() -> {
                try (var input = process.getOutputStream()) {
                    input.write(faceImage);
                }
                try (var output = process.getInputStream()) {
                    String reply = new String(output.readNBytes(8), StandardCharsets.US_ASCII);
                    return decodeResult(process.waitFor(), reply);
                }
            });
            Thread.startVirtualThread(exchange);
            return exchange.get(MATCH_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            throw new IOException("Face matcher timed out.", e);
        } catch (ExecutionException e) {
            throw new IOException("Face matcher communication failed.", e.getCause());
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly();
                process.waitFor(2, TimeUnit.SECONDS);
            }
        }
    }

    static boolean decodeResult(int status, String reply) throws IOException {
        if (status == 0 && reply.equals("True\n")) {
            return true;
        }
        if (status == 3 && reply.equals("False\n")) {
            return false;
        }
        throw new IOException("Invalid matcher response, exit status " + status);
    }
}
