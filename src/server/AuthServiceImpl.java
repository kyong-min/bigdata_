package server;

import interface_.AuthService;
import util.AuthInput;
import util.LockoutManager;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.ObjectInputFilter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.rmi.RemoteException;
import java.sql.SQLException;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

public class AuthServiceImpl implements AuthService {
    private static final Logger LOGGER = Logger.getLogger(AuthServiceImpl.class.getName());
    private static final int MATCH_TIMEOUT_SECONDS = 15;
    private final AccessRepository repository;
    private final Semaphore matchSlots = new Semaphore(4);
    private final Set<String> activeEmployees = ConcurrentHashMap.newKeySet();
    private final LockoutManager lockouts = new LockoutManager();
    private final String python = System.getenv().getOrDefault("FACE_PYTHON", "python");
    private final Path script = Path.of("fracs", "auth_face.py").toAbsolutePath();

    AuthServiceImpl(AccessRepository repository) {
        this.repository = repository;
    }

    @Override
    public boolean authenticateFace(String employeeId, byte[] faceImage) throws RemoteException {
        if (!AuthInput.isValidEmployeeId(employeeId)
                || faceImage == null || faceImage.length == 0 || faceImage.length > MAX_IMAGE_BYTES) {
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
            if (!isBoundedJpeg(faceImage)) {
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
                boolean matched = matchFace(registeredId, faceImage);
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

    private boolean matchFace(String employeeId, byte[] faceImage)
            throws IOException, InterruptedException {
        Path image = Files.createTempFile("face-verification-", ".jpg");
        Process process = null;
        try {
            Files.write(image, faceImage);
            ProcessBuilder matcher = new ProcessBuilder(python, script.toString(), image.toString(), employeeId)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.INHERIT);
            matcher.environment().remove("EMPLOYEE_DB_PASSWORD");
            process = matcher.start();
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
}
