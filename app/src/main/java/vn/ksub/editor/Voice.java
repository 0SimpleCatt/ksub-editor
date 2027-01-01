package vn.ksub.editor;

import android.content.Context;
import com.k2fsa.sherpa.onnx.GeneratedAudio;
import com.k2fsa.sherpa.onnx.OfflineTts;
import com.k2fsa.sherpa.onnx.OfflineTtsConfig;
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig;
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Enumeration;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Thuyết minh bằng Piper (giọng Việt vais1000) nâng cao độ cho giống giọng bé, chạy trên máy. */
final class Voice {
    private static final String PACK = "https://github.com/0SimpleCatt/ksub-editor/releases/download/voice-v1/piper.zip";
    private static final float PITCH = 1.25f;

    private static native float speed(float naturalSecs, float roomSecs, float pitch);
    private static native float[] raise(float[] samples, float ratio);

    /** Tải giọng đọc một lần (~70 MB), không nằm trong APK để mỗi lần cập nhật app đỡ nặng. */
    static File install(Context context, IntConsumer percent, BooleanSupplier stop) throws IOException {
        File home = new File(context.getNoBackupFilesDir(), "piper-v1");
        if (home.isDirectory()) return home;
        File zip = new File(context.getCacheDir(), "piper.zip"), part = new File(home.getPath() + ".tmp");
        HttpURLConnection c = (HttpURLConnection) new URL(PACK).openConnection();
        c.setConnectTimeout(30_000);
        c.setReadTimeout(60_000);
        try {
            if (c.getResponseCode() != 200) throw new IOException("Không tải được giọng đọc, mã " + c.getResponseCode());
            long total = c.getContentLengthLong(), got = 0;
            try (InputStream in = c.getInputStream(); java.io.OutputStream out = Files.newOutputStream(zip.toPath())) {
                byte[] chunk = new byte[65536];
                for (int n; (n = in.read(chunk)) > 0; ) {
                    if (stop.getAsBoolean()) throw new IOException("Đã dừng");
                    out.write(chunk, 0, n);
                    got += n;
                    if (total > 0) percent.accept((int) (100 * got / total));
                }
            }
            if (total > 0 && got != total) throw new IOException("Tải giọng đọc bị đứt, thử lại");
        } finally {
            c.disconnect();
        }
        try (ZipFile pack = new ZipFile(zip)) {
            for (Enumeration<? extends ZipEntry> all = pack.entries(); all.hasMoreElements(); ) {
                ZipEntry entry = all.nextElement();
                File file = new File(part, entry.getName());
                if (!file.getCanonicalPath().startsWith(part.getCanonicalPath() + File.separator))
                    throw new IOException("Gói giọng đọc hỏng");
                if (entry.isDirectory()) continue;
                file.getParentFile().mkdirs();
                try (InputStream in = pack.getInputStream(entry)) {
                    Files.copy(in, file.toPath(), StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
        zip.delete();
        if (!part.renameTo(home)) throw new IOException("Không giải nén được giọng đọc");
        return home;
    }

    /** Đọc từng câu vào một file WAV dài bằng video; câu dài quá thì câu sau lùi lại, không đè tiếng. */
    static void speak(File home, List<long[]> times, List<String> texts, long durationMs, File target,
            IntConsumer percent, BooleanSupplier stop) throws IOException {
        OfflineTtsVitsModelConfig vits = new OfflineTtsVitsModelConfig();
        vits.setModel(new File(home, "model.onnx").getPath());
        vits.setTokens(new File(home, "tokens.txt").getPath());
        vits.setDataDir(new File(home, "espeak-ng-data").getPath());
        OfflineTtsModelConfig model = new OfflineTtsModelConfig();
        model.setVits(vits);
        model.setNumThreads(4);
        OfflineTtsConfig config = new OfflineTtsConfig();
        config.setModel(model);
        OfflineTts tts = new OfflineTts(null, config);
        File part = new File(target.getPath() + ".tmp");
        try (RandomAccessFile out = new RandomAccessFile(part, "rw")) {
            int rate = tts.sampleRate();
            long total = durationMs * rate / 1000, written = 0;
            out.setLength(0);
            out.write(new byte[44]);  // chỗ cho phần đầu WAV, ghi sau
            for (int i = 0; i < texts.size(); i++) {
                if (stop.getAsBoolean()) throw new IOException("Đã dừng");
                long start = Math.max(written, times.get(i)[0] * rate / 1000);
                if (start >= total) break;
                long next = i + 1 < times.size() ? times.get(i + 1)[0] : durationMs;
                float room = Math.max(0.1f, (next * rate / 1000 - start) / (float) rate);
                GeneratedAudio audio = tts.generate(texts.get(i), 0, 1 / PITCH);
                float natural = audio.getSamples().length / (float) rate / PITCH;
                if (natural > room) audio = tts.generate(texts.get(i), 0, speed(natural, room, PITCH));
                float[] clip = raise(audio.getSamples(), PITCH);
                silence(out, start - written);
                int length = (int) Math.min(clip.length, total - start);
                ByteBuffer pcm = ByteBuffer.allocate(length * 2).order(ByteOrder.LITTLE_ENDIAN);
                for (int s = 0; s < length; s++) pcm.putShort((short) (Math.max(-1, Math.min(1, clip[s])) * 32767));
                out.write(pcm.array());
                written = start + length;
                percent.accept(100 * (i + 1) / texts.size());
            }
            silence(out, total - written);
            int bytes = (int) (out.length() - 44);
            ByteBuffer head = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
            head.put("RIFF".getBytes()).putInt(36 + bytes).put("WAVEfmt ".getBytes()).putInt(16)
                    .putShort((short) 1).putShort((short) 1).putInt(rate).putInt(rate * 2)
                    .putShort((short) 2).putShort((short) 16).put("data".getBytes()).putInt(bytes);
            out.seek(0);
            out.write(head.array());
        } finally {
            tts.release();
        }
        if (!part.renameTo(target)) throw new IOException("Không lưu được file thuyết minh");
    }

    private static void silence(RandomAccessFile out, long samples) throws IOException {
        byte[] zero = new byte[65536];
        for (long left = samples * 2; left > 0; left -= zero.length) out.write(zero, 0, (int) Math.min(left, zero.length));
    }
}
