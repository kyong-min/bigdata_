package server;

import face.Filesafe;
import face.Vision;
import util.JavaProcess;
import org.opencv.core.*;
import org.opencv.imgcodecs.Imgcodecs;
import org.opencv.imgproc.Imgproc;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipFile;

public final class MatcherBenchmark {
    private static final String ID = "Bench01", POSES = "NENMNSNEN";

    private static byte[] packet(String zip) throws Exception {
        face.NativeLibraries.loadOpenCv();
        try (var data = new ZipFile(zip)) {
            Mat face = Vision.decode(data.getInputStream(data.getEntry("s1/1.pgm")).readAllBytes());
            var jpeg = new MatOfByte();
            try {
                Imgproc.resize(face, face, new Size(200, 200));
                Imgcodecs.imencode(".jpg", face, jpeg);
                byte[] bytes = jpeg.toArray();
                Filesafe.publish(ID, bytes, () -> {});
                var packet = new ByteArrayOutputStream();
                var out = new DataOutputStream(packet);
                for (int i = 0; i < interface_.AuthService.SAMPLES; i++) {
                    out.writeInt(bytes.length);
                    out.write(bytes);
                }
                return packet.toByteArray();
            } finally {
                jpeg.release();
                face.release();
            }
        }
    }

    private static void cold(byte[] packet) throws Exception {
        Process child = JavaProcess.matcher(ID, POSES).start();
        try {
            try (var input = child.getOutputStream()) {
                input.write(packet);
            }
            if (!child.waitFor(15, TimeUnit.SECONDS) || child.exitValue() != 3
                    || !new String(child.getInputStream().readAllBytes()).equals("False\n"))
                throw new AssertionError("Unexpected one-shot result");
        } finally {
            child.destroyForcibly();
        }
    }

    public static void main(String[] args) throws Exception {
        // The harness creates a new dataset in a disposable working directory.
        Files.createDirectory(Filesafe.DATA);
        byte[] packet = packet(args[0]);
        double[] cold = new double[7], warm = new double[7];
        try (var pool = new MatcherPool()) {
            pool.warmUp();
            if (pool.match(ID, packet, POSES)) throw new AssertionError("Replay accepted");
            for (int i = 0; i < cold.length; i++) {
                long start = System.nanoTime();
                cold(packet);
                long mid = System.nanoTime();
                if (pool.match(ID, packet, POSES)) throw new AssertionError("Replay accepted");
                cold[i] = (mid - start) / 1e6;
                warm[i] = (System.nanoTime() - mid) / 1e6;
            }
            Files.move(Filesafe.photo(ID), Filesafe.DATA.resolve("removed"));
            try {
                pool.match(ID, packet, POSES);
                throw new AssertionError("Cached missing enrollment");
            } catch (IOException expected) {
                System.out.println("PASS missing reference detected after reuse");
            }
        }
        Arrays.sort(cold);
        Arrays.sort(warm);
        System.out.printf(Locale.ROOT, "Replay rejection n=7 median ms cold %.1f warm %.1f reduction %.1f%%%n",
                cold[3], warm[3], 100 * (1 - warm[3] / cold[3]));
    }
}
