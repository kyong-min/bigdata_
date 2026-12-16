package client;

import java.util.concurrent.TimeUnit;

enum CapturePace {
    STANDARD, RELAXED;

    int millis(int index, char pose) {
        if (this == RELAXED) return 1700;
        return index == 0 || pose != 'N' ? 1200 : 750;
    }

    void capture(int index, char pose, Runnable readFrame) {
        long duration = TimeUnit.MILLISECONDS.toNanos(millis(index, pose));
        long start = System.nanoTime();
        // Keep draining the camera while the user follows the prompt.
        do {
            readFrame.run();
        } while (System.nanoTime() - start < duration);
    }
}
