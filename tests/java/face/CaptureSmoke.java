package face;

import java.util.TreeMap;
import java.util.zip.ZipFile;
import org.opencv.core.*;

/** Optional model-backed capture checks using the existing Yale fixture. */
public final class CaptureSmoke {
    public static void main(String[] args) throws Exception {
        NativeLibraries.loadOpenCv();
        try (var guide = new CaptureGuide(); var zip = new ZipFile("output/pilot/yale.zip")) {
            var counts = new TreeMap<String, Integer>();
            var blank = Mat.zeros(480, 640, CvType.CV_8UC3);
            try {
                if (guide.inspect(blank, 'N') == null) throw new AssertionError("Blank accepted");
            } finally { blank.release(); }
            for (int i = 1; i <= 15; i++) {
                var frame = Vision.decode(Conditions.image(zip, i, "normal"));
                try {
                    String hint = guide.inspect(frame, 'N');
                    counts.merge(hint == null ? "ready" : hint, 1, Integer::sum);
                } finally { frame.release(); }
            }
            System.out.println(counts);
            if (!counts.containsKey("ready")) throw new AssertionError("No usable face");
        }
    }
}
