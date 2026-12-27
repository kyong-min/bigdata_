package face;

import static org.junit.jupiter.api.Assertions.*;

import java.util.*;
import org.junit.jupiter.api.Test;

class BaselineTest {
    @Test
    void separatedScoresAndMissingClass() {
        var run = new Baseline();
        run.score(.9, true);
        assertThrows(IllegalStateException.class, run::eer);
        run.score(.3, false);
        assertEquals(0, run.eer());
        assertThrows(IllegalArgumentException.class, () -> run.score(Double.NaN, true));
    }

    @Test
    void equalScoresMoveTogether() {
        var run = new Baseline();
        run.score(.5, true);
        run.score(.5, false);
        run.score(.5, false);
        assertEquals(.5, run.eer());
    }

    @Test
    void nearestRankAndRates() {
        var run = new Baseline();
        for (int i = 20; i > 0; i--) run.millis.add((double) i);
        assertEquals(19, run.percentile(95));
        assertEquals(10, run.percentile(50));
        var result = new Baseline.Result(10, 2, 100, 1);
        assertEquals(.2, result.frr());
        assertEquals(.01, result.far());
        assertThrows(IllegalArgumentException.class, () -> new Baseline.Result(0, 0, 1, 0));
    }

    private Baseline.Report report(int total, int rejected, int accepted, int passed) {
        return new Baseline.Report(1, .5, Map.of(),
                Map.of("test", new Baseline.Result(total, rejected, 100, accepted)),
                Map.of("clip", new Baseline.Attack(81, passed)), 0, 0, Map.of(),
                "", "", "", "", List.of());
    }

    @Test
    void detectsRegressionAndIncomparableRuns() {
        var base = report(10, 1, 0, 0);
        assertTrue(Baseline.regressions(base, report(10, 0, 0, 0)).isEmpty());
        assertEquals(List.of("test"), Baseline.regressions(base, report(10, 2, 0, 0)));
        assertEquals(List.of("test", "clip"), Baseline.regressions(base, report(10, 0, 1, 1)));
        assertThrows(IllegalStateException.class,
                () -> Baseline.regressions(base, report(9, 0, 0, 0)));
    }
}
