package face;

import java.nio.ByteBuffer;
import java.util.Arrays;

/** One encrypted record. SFT1 uses the pinned SFace and mirror preprocessing. */
public final class Templates {
    private static final int MAGIC = 0x53465431;
    private static final int HEADER = 8 + 2 * 128 * Float.BYTES;
    private final float[][] vectors;
    private final double[] squaredNorms;

    private Templates(float[]... vectors) {
        squaredNorms = new double[vectors.length];
        for (int i = 0; i < vectors.length; i++) {
            float[] v = vectors[i] = vectors[i].clone();
            squaredNorms[i] = Vision.dot(v, v);
            if (v.length != 128 || !(Math.abs(squaredNorms[i] - 1) < .001))
                throw new IllegalArgumentException("Invalid template");
            for (int j = 0; j < i; j++)
                if (!(Vision.dot(v, vectors[j]) > Vision.MATCH))
                    throw new IllegalArgumentException("Inconsistent templates");
        }
        this.vectors = vectors;
    }

    public static Templates single(float[] primary) { return new Templates(primary); }

    public static Templates triple(float[] primary, float[] middle, float[] last) {
        return new Templates(primary, middle, last);
    }

    public float[] primary() { return vectors[0].clone(); }

    public boolean matches(float[] probe) {
        double first = Vision.dot(vectors[0], probe);
        if (vectors.length == 1) return first > Vision.MATCH;
        if (!(first > Vision.REVIEW)) return false;
        int votes = first > Vision.MATCH ? 1 : 0;
        for (int i = 1; i < vectors.length; i++)
            if (Vision.dot(vectors[i], probe) > Vision.MATCH) votes++;
        return votes >= 2;
    }

    public double duplicateScore(Templates other) {
        double best = -1;
        for (int i = 0; i < vectors.length; i++)
            for (int j = 0; j < other.vectors.length; j++) {
                double norm = Math.sqrt(squaredNorms[i] * other.squaredNorms[j]);
                best = Math.max(best, Vision.dot(vectors[i], other.vectors[j]) / norm);
            }
        if (!Double.isFinite(best)) throw new SecurityException();
        return Math.min(1, best);
    }

    private static int offset(byte[] data) {
        if (data.length < 3 || data.length > Filesafe.LIMIT) throw new IllegalArgumentException();
        int pos = 0;
        if (data.length >= HEADER + 3 && ByteBuffer.wrap(data).getInt() == MAGIC) {
            if (ByteBuffer.wrap(data).getInt(4) != data.length - HEADER)
                throw new IllegalArgumentException("Invalid template length");
            pos = HEADER;
        }
        if (data[pos] != -1 || data[pos + 1] != (byte) 0xd8 || data[pos + 2] != -1)
            throw new IllegalArgumentException("Invalid portrait");
        return pos;
    }

    public static byte[] portrait(byte[] data) {
        int pos = offset(data);
        return pos == 0 ? data : Arrays.copyOfRange(data, pos, data.length);
    }

    public byte[] encode(byte[] jpeg) {
        if (offset(jpeg) != 0 || vectors.length != 3 || jpeg.length > Filesafe.LIMIT - HEADER)
            throw new IllegalArgumentException();
        var bytes = ByteBuffer.allocate(HEADER + jpeg.length).putInt(MAGIC).putInt(jpeg.length);
        for (int i = 1; i < 3; i++)
            for (float value : vectors[i]) bytes.putFloat(value);
        return bytes.put(jpeg).array();
    }

    public static Templates read(byte[] data, float[] primary) {
        if (offset(data) == 0) return single(primary);
        var values = ByteBuffer.wrap(data).position(8).asFloatBuffer();
        var middle = new float[128];
        var last = new float[128];
        values.get(middle).get(last);
        return triple(primary, middle, last);
    }
}
