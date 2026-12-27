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

    @Test void dimensionBoundaryAndFramingErrors() throws Exception {
        for (int width : new int[]{720, 721}) {
            var jpeg = new ByteArrayOutputStream();
            ImageIO.write(new BufferedImage(width, 32, BufferedImage.TYPE_INT_RGB), "jpeg", jpeg);
            var packet = ByteBuffer.allocate((4 + jpeg.size()) * 13);
            for (int i = 0; i < 13; i++) packet.putInt(jpeg.size()).put(jpeg.toByteArray());
            assertEquals(width == 720, AuthServiceImpl.validSequence(packet.array()));
            assertFalse(AuthServiceImpl.validSequence(java.util.Arrays.copyOf(packet.array(), packet.capacity() - 1)));
            assertFalse(AuthServiceImpl.validSequence(java.util.Arrays.copyOf(packet.array(), packet.capacity() + 1)));
            packet.putInt(0, Integer.MAX_VALUE);
            assertFalse(AuthServiceImpl.validSequence(packet.array()));
            packet.putInt(0, -1);
            assertFalse(AuthServiceImpl.validSequence(packet.array()));
        }
    }
}
