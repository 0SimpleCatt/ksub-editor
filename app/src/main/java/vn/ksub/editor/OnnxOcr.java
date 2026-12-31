package vn.ksub.editor;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;
import android.content.Context;
import android.graphics.Bitmap;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.FloatBuffer;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Collections;

/** Nhận chữ một dòng phụ đề bằng model PP-OCRv6 medium (RapidOCR), chạy ngay trên máy. */
final class OnnxOcr implements AutoCloseable {
    private final OrtEnvironment env = OrtEnvironment.getEnvironment();
    private final OrtSession session;
    private final String[] chars;
    String raw = "";  // chữ và độ tin cậy của lần đọc gần nhất, kể cả khi bị loại
    float score;
    String cut = "";  // chữ điểm thấp bị bỏ ở hai mép, để ghi log

    OnnxOcr(Context context) throws IOException, OrtException {
        // Model ~77 MB: chép ra file một lần để onnxruntime tự đọc, không nạp qua bộ nhớ Java. Đổi model thì đổi tên file.
        File model = new File(context.getNoBackupFilesDir(), "rec-v6m.onnx");
        if (!model.exists()) {
            File part = new File(model.getPath() + ".tmp");
            try (InputStream in = context.getAssets().open("rec.onnx")) {
                Files.copy(in, part.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
            if (!part.renameTo(model)) throw new IOException("Không chép được model OCR");
        }
        session = env.createSession(model.getPath(), new OrtSession.SessionOptions());
        String list = session.getMetadata().getCustomMetadata().get("character");
        if (list == null) throw new IOException("Model OCR thiếu bảng ký tự");
        chars = list.split("\n");
    }

    /** Kết quả lần đọc gần nhất kèm độ tin cậy, "" nếu không thấy chữ đủ rõ. */
    String text() {
        return score < 0.6f || raw.isEmpty() ? "" : raw + "\t" + Math.round(score * 100);
    }

    void read(Bitmap line) throws OrtException {
        line = tighten(line);
        int height = 48;
        int width = Math.max(16, Math.min(2000, (int) Math.ceil(height * (double) line.getWidth() / line.getHeight())));
        int padded = Math.max(320, width);
        Bitmap scaled = Bitmap.createScaledBitmap(line, width, height, true);
        int[] pixels = new int[width * height];
        scaled.getPixels(pixels, 0, width, 0, 0, width, height);
        float[] data = new float[3 * height * padded];
        for (int y = 0; y < height; y++)
            for (int x = 0; x < width; x++) {
                int p = pixels[y * width + x];
                for (int c = 0; c < 3; c++)  // thứ tự B, G, R như lúc huấn luyện
                    data[c * height * padded + y * padded + x] = ((p >> (8 * c)) & 255) / 127.5f - 1;
            }
        try (OnnxTensor input = OnnxTensor.createTensor(env, FloatBuffer.wrap(data), new long[] {1, 3, height, padded});
                OrtSession.Result result = session.run(
                        Collections.singletonMap(session.getInputNames().iterator().next(), input))) {
            decode(((float[][][]) result.get(0).getValue())[0]);
        }
    }

    private static Bitmap tighten(Bitmap part) {
        int w = part.getWidth(), h = part.getHeight();
        int[] pixels = new int[w * h];
        part.getPixels(pixels, 0, w, 0, 0, w, h);
        boolean[] mask = Cues.textMask(pixels, w, h);
        int cols = (w + 2) / 3;
        int[] rows = Cues.textRows(mask, cols);
        if (rows == null) return part;  // không thấy rõ viền chữ thì giữ nguyên
        int top = rows[0] * 3;
        int[] side = Cues.textCols(mask, cols, rows[0], rows[1]);
        int left = side == null ? 0 : side[0] * 3, right = side == null ? w : Math.min(w, side[1] * 3);
        return Bitmap.createBitmap(part, left, top, right - left, Math.min(h, rows[1] * 3) - top);
    }

    /** Giải mã CTC: bỏ ký tự trống (0) và ký tự lặp liền nhau. */
    private void decode(float[][] steps) {
        String[] found = new String[steps.length];
        float[] prob = new float[steps.length];
        int count = 0, last = 0;
        for (float[] step : steps) {
            int best = 0;
            for (int i = 1; i < step.length; i++)
                if (step[i] > step[best]) best = i;
            if (best != 0 && best != last) {
                found[count] = best <= chars.length ? chars[best - 1] : " ";
                prob[count++] = step[best];
            }
            last = best;
        }
        int[] keep = Cues.solid(found, prob, count);
        StringBuilder text = new StringBuilder(), dropped = new StringBuilder();
        float total = 0;
        for (int i = 0; i < count; i++)
            if (i >= keep[0] && i < keep[1]) {
                text.append(found[i]);
                total += prob[i];
            } else dropped.append(found[i]).append(Math.round(prob[i] * 100));
        raw = text.toString().trim();
        score = count == 0 ? 0 : total / (keep[1] - keep[0]);
        cut = dropped.toString();
    }

    @Override
    public void close() throws OrtException {
        session.close();
    }
}
