package server;

import static org.junit.jupiter.api.Assertions.*;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

class MotionPacketTest {
    @Test void requiresExactlyThirteenImagesBeforeInference() throws Exception {
        var jpeg = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(32, 32, BufferedImage.TYPE_INT_RGB), "jpeg", jpeg);
        for (int count : new int[]{9, 12, 13, 14}) {
            var packet = ByteBuffer.allocate((4 + jpeg.size()) * count);
            for (int i = 0; i < count; i++) packet.putInt(jpeg.size()).put(jpeg.toByteArray());
            assertEquals(count == 13, AuthServiceImpl.validSequence(packet.array()));
        }
    }
}
