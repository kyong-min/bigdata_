package face;

import com.google.gson.*;
import java.nio.file.*;
import java.util.*;
import org.opencv.core.Core;

/** Offline public fixtures only. No per-person scores or embeddings leave this process. */
public final class Baseline {
    private static final Gson JSON = new GsonBuilder().setPrettyPrinting().create();
    final Map<String, Result> comparisons = new TreeMap<>();
    final Map<String, Attack> attacks = new TreeMap<>();
    final List<Double> millis = new ArrayList<>();
    private final Map<Double, int[]> scores = new TreeMap<>(Comparator.reverseOrder());

    record Result(int genuine, int rejected, int impostors, int accepted, double frr, double far) {
        Result(int genuine, int rejected, int impostors, int accepted) {
            this(genuine, rejected, impostors, accepted,
                    (double) rejected / genuine, (double) accepted / impostors);
            if (genuine <= 0 || impostors <= 0 || rejected < 0 || rejected > genuine
                    || accepted < 0 || accepted > impostors) throw new IllegalArgumentException();
        }
    }

    record Attack(int attempts, int passed, double passRate) {
        Attack(int attempts, int passed) {
            this(attempts, passed, (double) passed / attempts);
        }
    }

    void score(double value, boolean genuine) {
        if (!Double.isFinite(value)) throw new IllegalArgumentException();
        scores.computeIfAbsent(value, k -> new int[2])[genuine ? 0 : 1]++;
    }

    // Descending ROC sweep. Move tied scores together and interpolate the crossing.
    double eer() {
        int positives = scores.values().stream().mapToInt(a -> a[0]).sum();
        int negatives = scores.values().stream().mapToInt(a -> a[1]).sum();
        if (positives == 0 || negatives == 0) throw new IllegalStateException("Missing class");
        double far = 0, frr = 1;
        for (int[] bin : scores.values()) {
            double add = (double) bin[1] / negatives, drop = (double) bin[0] / positives;
            if (far + add >= frr - drop)
                return far + add * (frr - far) / (add + drop);
            far += add;
            frr -= drop;
        }
        throw new IllegalStateException();
    }

    double percentile(int p) {
        return millis.stream().sorted().toList().get((millis.size() * p + 99) / 100 - 1);
    }

    record Report(int protocol, double threshold, Map<String, String> fixtures,
            Map<String, Result> comparisons, Map<String, Attack> attacks,
            double orlScoredEer, int orlMissingProbes, Map<String, Double> orlSingleProbeMs,
            String java, String os, String arch, String opencv, List<String> unmeasured) {}

    static List<String> regressions(Report base, Report now) {
        if (base.protocol != now.protocol || base.threshold != now.threshold
                || !base.fixtures.equals(now.fixtures)
                || !base.comparisons.keySet().equals(now.comparisons.keySet())
                || !base.attacks.keySet().equals(now.attacks.keySet()))
            throw new IllegalStateException("Incompatible baseline");
        var errors = new ArrayList<String>();
        now.comparisons.forEach((name, r) -> {
            var b = base.comparisons.get(name);
            if (r.genuine != b.genuine || r.impostors != b.impostors)
                throw new IllegalStateException("Trial count changed " + name);
            if (r.accepted > b.accepted || r.rejected > b.rejected) errors.add(name);
        });
        now.attacks.forEach((name, r) -> {
            var b = base.attacks.get(name);
            if (r.attempts != b.attempts) throw new IllegalStateException("Attack count changed");
            if (r.passed > b.passed) errors.add(name);
        });
        if (now.orlMissingProbes > base.orlMissingProbes) errors.add("missing probes");
        return errors;
    }

    public static void main(String[] args) throws Exception {
        var fixtures = new TreeMap<String, String>();
        for (String name : List.of("att_faces.zip", "pilot/yale.zip", "pilot/avatar.mp4"))
            fixtures.put(name, Filesafe.hash(Filesafe.read(Path.of("output", name), 20_000_000)));
        var path = Path.of("verification/motion-baseline.json");
        Report base = JSON.fromJson(Files.readString(path), Report.class);
        if (!fixtures.equals(base.fixtures)) throw new IllegalStateException("Fixture mismatch");
        var run = new Baseline();
        Benchmark.run(run);
        Conditions.run(run);
        var report = new Report(2, Vision.MATCH, fixtures, run.comparisons, run.attacks,
                run.eer(), 360 - run.millis.size(),
                Map.of("p50", run.percentile(50), "p95", run.percentile(95)),
                System.getProperty("java.version"), System.getProperty("os.name"),
                System.getProperty("os.arch"), Core.VERSION,
                List.of("employee_accuracy", "live_thirteen_frame_success", "APCER", "BPCER", "door_latency"));
        Files.writeString(Path.of("target/auth-evaluation.json"), JSON.toJson(report) + "\n");
        var errors = regressions(base, report);
        if (!errors.isEmpty()) throw new AssertionError("Regression " + errors);
        System.out.println("PASS target/auth-evaluation.json");
    }
}
