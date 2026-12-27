package face;

import util.Events;
import util.Events.Code;

import registration.Transport;

import util.AuthInput;

import java.nio.file.*;
import java.util.*;

/** Aggregate-only offline evaluation. Never opens the production database. */
public final class Evaluate {
    private final Set<String> seen = new HashSet<>();

    private byte[] unique(Path p, String id, boolean enrolled) throws Exception {
        byte[] data =
                p.toString().endsWith(".face")
                        ? Filesafe.decrypt(p, id)
                        : Filesafe.read(p, Filesafe.LIMIT);
        byte[] original = data;
        if (enrolled) data = Templates.portrait(data);
        if (data.length < 3
                || data[0] != -1
                || data[1] != (byte) 0xd8
                || data[2] != -1
                || !seen.add(Filesafe.hash(data)))
            throw new IllegalArgumentException("Invalid or duplicate JPEG");
        return original;
    }

    private static List<Path> list(Path dir, String pattern) throws Exception {
        if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS))
            throw new IllegalArgumentException();
        try (var files = Files.list(dir)) {
            return files.filter(f -> f.getFileName().toString().matches(pattern)).toList();
        }
    }

    private void evaluate(Vision v, Path root, boolean live) throws Exception {
        Map<String, Templates> gallery = new HashMap<>();
        for (Path path : list(root.resolve("enrolled"), ".+[.](face|jpg)")) {
            String name = path.getFileName().toString(),
                    id = name.substring(0, name.lastIndexOf('.'));
            if (!AuthInput.isValidEmployeeId(id)
                    || gallery.put(id, v.templates(unique(path, id, true))) != null)
                throw new IllegalArgumentException("Invalid subject");
        }
        var probes = root.resolve("probes");
        if (gallery.size() < 2
                || !new HashSet<>(
                                list(probes, ".*").stream()
                                        .filter(Files::isDirectory)
                                        .map(p -> p.getFileName().toString())
                                        .toList())
                        .equals(gallery.keySet()))
            throw new IllegalArgumentException("Subject mismatch");
        int trials = 0, rejected = 0, wrong = 0, failed = 0;
        for (String id : gallery.keySet()) {
            var paths = list(probes.resolve(id), live ? ".*" : ".+[.]jpg");
            if (paths.isEmpty()) throw new IllegalArgumentException("Missing probes");
            for (var path : paths) {
                trials++;
                var accepted = new HashSet<String>();
                if (!live) {
                    var probe = v.candidate(unique(path, id, false));
                    if (probe == null) failed++;
                    else
                        gallery.forEach(
                                (owner, ref) -> {
                                    if (ref.matches(probe)) accepted.add(owner);
                                });
                } else {
                    String name = path.getFileName().toString(),
                            poses = name.substring(name.lastIndexOf('_') + 1);
                    poses = Motion.steps(poses);
                    if (list(path, ".+[.]jpg").size() != poses.length())
                        throw new IllegalArgumentException();
                    var sequences = new HashMap<String, Vision.Sequence>();
                    gallery.forEach((owner, ref) -> sequences.put(owner, v.new Sequence(ref)));
                    int size = 0;
                    for (int i = 0; i < poses.length(); i++) {
                        byte[] data = unique(path.resolve((i + 1) + ".jpg"), id, false);
                        size += data.length + 4;
                        if (size > Filesafe.LIMIT) throw new IllegalArgumentException();
                        var frame = Vision.decode(data);
                        try {
                            char pose = poses.charAt(i);
                            sequences.values().removeIf(s -> s.accept(frame, pose) != null);
                        } finally {
                            frame.release();
                        }
                    }
                    accepted.addAll(sequences.keySet());
                }
                if (!accepted.remove(id)) rejected++;
                wrong += accepted.size();
            }
        }
        long impostors = (long) trials * (gallery.size() - 1);
        var result = new LinkedHashMap<String, Object>();
        result.put("subjects", gallery.size());
        result.put("genuine_trials", trials);
        result.put("false_rejections", rejected);
        result.put("FRR", (double) rejected / trials);
        result.put("impostor_trials", impostors);
        result.put("false_acceptances", wrong);
        result.put("FAR", (double) wrong / impostors);
        if (!live) result.put("failed_before_comparison", failed);
        System.out.println(Transport.JSON.toJson(result));
    }

    public static void main(String[] args) {
        Events.cli(Code.FACE_EVALUATE, () -> runCommand(args));
    }

    private static void runCommand(String[] args) throws Exception {
        if (args.length != 1 && !(args.length == 2 && args[1].equals("--live")))
            throw new IllegalArgumentException();
        try (var vision = new Vision()) {
            new Evaluate().evaluate(vision, Path.of(args[0]), args.length == 2);
        }
    }
}
