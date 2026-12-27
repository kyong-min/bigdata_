package face;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Map;
import java.util.Arrays;
import org.junit.jupiter.api.*;
import org.opencv.core.*;

class CaptureGuideTest {
    private Mat gray;
    private Landmarks.Face face;

    @BeforeEach void setup() {
        NativeLibraries.loadOpenCv();
        gray = new Mat(240, 240, CvType.CV_8UC1);
        float[] x = new float[264], y = new float[264];
        Arrays.fill(x, 120);
        Arrays.fill(y, 120);
        x[0] = y[0] = 40;
        x[2] = y[2] = 200;
        x[33] = 80;
        x[263] = 160;
        y[33] = y[263] = 90;
        face = new Landmarks.Face(x, y, Map.of("eyeBlinkLeft", 0f, "eyeBlinkRight", 0f,
                "jawOpen", 0f, "mouthSmileLeft", 0f, "mouthSmileRight", 0f));
    }

    @AfterEach void release() {
        if (gray != null) gray.release();
    }

    private String hint() { return CaptureGuide.feedback(gray, face, 'N'); }

    @Test void lightingAndBlur() {
        gray.setTo(new Scalar(30));
        assertTrue(hint().contains("어두"));
        gray.setTo(new Scalar(220));
        assertTrue(hint().contains("밝아"));
        gray.setTo(new Scalar(120));
        assertTrue(hint().contains("흐려"));
        var half = gray.colRange(0, 120);
        try {
            half.setTo(new Scalar(255));
            assertTrue(hint().contains("그림자"));
        } finally {
            half.release();
        }
    }

    @Test void positionAndDistance() {
        face.x()[0] = 0;
        assertTrue(hint().contains("중앙"));
        face.x()[0] = 80;
        face.x()[2] = 160;
        assertTrue(hint().contains("가까이"));
    }

    @Test void angleAndExpression() {
        Core.randu(gray, 70, 170);
        assertNull(hint());
        assertNotNull(CaptureGuide.feedback(gray, face, 'M'));
        face.y()[33] = 115;
        assertTrue(hint().contains("정면"));
    }
}
