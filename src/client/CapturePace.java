package client;

import java.util.concurrent.TimeUnit;

enum CapturePace {
    STANDARD, RELAXED;

    int millis(int index, char pose) {
        if (Character.isLowerCase(pose)) return 0;
        if (this == RELAXED) return 1700;
        if (index == 0) return 600;
        return pose == 'N' ? 300 : 400;
    }

    interface FrameReader {
        boolean read(boolean eligible);
    }

    void capture(int index, char pose, FrameReader readFrame) {
        long duration = TimeUnit.MILLISECONDS.toNanos(millis(index, pose));
        long start = System.nanoTime();
        // Keep draining the camera while the user follows the prompt.
        while (true) {
            boolean eligible = System.nanoTime() - start >= duration;
            if (readFrame.read(eligible) && eligible) return;
        }
    }
}
