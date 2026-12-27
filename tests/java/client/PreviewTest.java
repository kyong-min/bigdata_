package client;

import face.NativeLibraries;
import java.awt.image.BufferedImage;
import org.junit.jupiter.api.Test;
import org.opencv.core.*;
import static org.junit.jupiter.api.Assertions.*;

class PreviewTest {
    @Test void previewIsBoundedAndIndependentOfCamera() {
        NativeLibraries.loadOpenCv();
        var mat = new Mat(680, 480, CvType.CV_8UC3, new Scalar(10, 20, 30));
        try {
            BufferedImage image = ClientMain.previewImage(mat);
            mat.setTo(Scalar.all(0));
            assertEquals(510, image.getHeight());
            assertEquals(360, image.getWidth());
            assertEquals(0x1e140a, image.getRGB(1, 1) & 0xffffff);
        } finally { mat.release(); }
    }
}
