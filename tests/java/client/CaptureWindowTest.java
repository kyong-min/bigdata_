package client;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;
import java.util.concurrent.atomic.AtomicInteger;

class CaptureWindowTest {
    @Test void expiresBeforeServer() {
        assertEquals(30, ClientMain.remaining(0));
        assertEquals(1, ClientMain.remaining(29_999_999_999L));
        assertThrows(ClientMain.CaptureTimeout.class, () -> ClientMain.remaining(30_000_000_000L));
    }

    @Test void badFrameAfterMinimumTimeRequiresRetry() {
        var calls = new AtomicInteger();
        CapturePace.STANDARD.capture(1, 'N', eligible -> {
            int n = calls.incrementAndGet();
            if (n == 1) {
                try { Thread.sleep(350); }
                catch (InterruptedException e) { throw new AssertionError(e); }
            }
            return n != 2;
        });
        assertEquals(3, calls.get());
    }
}
