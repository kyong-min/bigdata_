package face;

import com.sun.jna.*;
import com.sun.jna.ptr.PointerByReference;

import org.opencv.core.Mat;
import org.opencv.imgproc.Imgproc;

import java.util.*;

final class Landmarks implements AutoCloseable {
    // MediaPipe 1.4.0 C ABI (64 bit). Refuse a different layout before accessing native memory.
    interface Api extends Library {
        int MpFaceLandmarkerCreate(
                Pointer options, PointerByReference handle, PointerByReference error);

        int MpImageCreateFromUint8Data(
                int fmt,
                int width,
                int height,
                Pointer bytes,
                int n,
                PointerByReference image,
                PointerByReference error);

        int MpFaceLandmarkerDetectImage(
                Pointer handle,
                Pointer image,
                Pointer opts,
                Pointer result,
                PointerByReference error);

        void MpFaceLandmarkerCloseResult(Pointer result);

        int MpFaceLandmarkerClose(Pointer handle, PointerByReference error);

        void MpImageFree(Pointer image);

        void MpErrorFree(Pointer error);
    }

    // Keep the preloaded dependency reachable for the lifetime of the detector.
    private final NativeLibrary dxCompiler;
    private final Api api;
    private final Pointer handle;
    private final PointerByReference error = new PointerByReference();

    private void check(int code) {
        if (code == 0) return;
        if (error.getValue() != null) api.MpErrorFree(error.getValue());
        error.setValue(null);
        throw new IllegalStateException("MediaPipe status " + code);
    }

    Landmarks() throws Exception {
        var files = NativeLibraries.verified();
        if (Native.POINTER_SIZE != 8) throw new SecurityException("Unsupported MediaPipe ABI");
        // Use the selected DLL directory and System32, never a working-directory PATH entry.
        Map<String, ?> flags = files.dxCompiler() == null ? Map.of()
                : Map.of(Library.OPTION_OPEN_FLAGS, 0x100 | 0x800);
        dxCompiler = files.dxCompiler() == null ? null
                : NativeLibrary.getInstance(files.dxCompiler().toString(), flags);
        api = Native.load(files.library().toString(), Api.class, flags);
        byte[] model =
                Vision.model(
                        "face_landmarker.task",
                        "64184e229b263107bc2b804c6625db1341ff2bb731874b0bcc2fe6544e0bc9ff");
        try (var options = new Memory(184);
                var buffer = new Memory(model.length)) {
            options.clear();
            buffer.write(0, model, 0, model.length);
            options.setPointer(0, buffer);
            options.setInt(8, model.length);
            options.setInt(24, -1);
            options.setInt(144, 1); // IMAGE
            options.setInt(148, 2); // detect extra faces
            for (int i = 152; i <= 160; i += 4) options.setFloat(i, .5f);
            options.setByte(164, (byte) 1);
            var out = new PointerByReference();
            check(api.MpFaceLandmarkerCreate(options, out, error));
            handle = out.getValue();
        }
    }

    record Face(float[] x, float[] y, Map<String, Float> scores) {}

    private int detected;

    String faceHint() {
        return detected > 1 ? "다른 분은 화면 밖으로 이동해 주세요" : "얼굴 전체가 보이도록 카메라를 바라보세요";
    }

    Face detect(Mat frame) {
        var rgb = new Mat();
        try (var result = new Memory(48)) {
            result.clear();
            Imgproc.cvtColor(frame, rgb, Imgproc.COLOR_BGR2RGB);
            var image = new PointerByReference();
            check(
                    api.MpImageCreateFromUint8Data(
                            1,
                            rgb.cols(),
                            rgb.rows(),
                            new Pointer(rgb.dataAddr()),
                            (int) rgb.total() * 3,
                            image,
                            error));
            try {
                check(
                        api.MpFaceLandmarkerDetectImage(
                                handle, image.getValue(), null, result, error));
                try {
                    detected = result.getInt(8);
                    if (detected != 1 || result.getInt(24) != 1) return null;
                    var landmarks = result.getPointer(0);
                    var categories = result.getPointer(16);
                    int n = landmarks.getInt(8), count = categories.getInt(8);
                    if (n < 264 || n > 512 || count < 5 || count > 128) return null;
                    var points = landmarks.getPointer(0);
                    var scores = categories.getPointer(0);
                    float[] x = new float[n], y = new float[n];
                    for (int i = 0; i < n; i++) {
                        x[i] = points.getFloat(i * 40L) * frame.cols();
                        y[i] = points.getFloat(i * 40L + 4) * frame.rows();
                        if (!Float.isFinite(x[i] + y[i])) return null;
                    }
                    Map<String, Float> map = new HashMap<>();
                    for (int i = 0; i < count; i++) {
                        var name = scores.getPointer(i * 24L + 8);
                        if (name != null) map.put(name.getString(0), scores.getFloat(i * 24L + 4));
                    }
                    return new Face(x, y, map);
                } finally {
                    api.MpFaceLandmarkerCloseResult(result);
                }
            } finally {
                api.MpImageFree(image.getValue());
            }
        } finally {
            rgb.release();
        }
    }

    @Override
    public void close() {
        check(api.MpFaceLandmarkerClose(handle, error));
    }
}
