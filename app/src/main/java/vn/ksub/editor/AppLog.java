package vn.ksub.editor;

import android.content.Context;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Nhật ký để gửi đi nhờ sửa lỗi. Không bao giờ ghi API key vào đây. */
final class AppLog {
    private static final int MAX = 150_000;  // giữ đủ nhỏ để còn chép/chia sẻ được

    static synchronized void add(Context context, String line) {
        try {
            File file = file(context);
            if (file.length() > MAX * 2) {
                String all = read(context);
                Files.write(file.toPath(), all.substring(all.length() / 2).getBytes(StandardCharsets.UTF_8));
            }
            String stamp = new SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(new Date());
            Files.write(file.toPath(), (stamp + " " + line + "\n").getBytes(StandardCharsets.UTF_8),
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException ignored) {
            // ghi log hỏng thì không được làm hỏng việc chính
        }
    }

    static synchronized String read(Context context) {
        try {
            String all = new String(Files.readAllBytes(file(context).toPath()), StandardCharsets.UTF_8);
            return all.length() > MAX ? all.substring(all.length() - MAX) : all;
        } catch (IOException e) {
            return "";
        }
    }

    static synchronized void clear(Context context) {
        file(context).delete();
    }

    private static File file(Context context) {
        return new File(context.getFilesDir(), "log.txt");
    }
}
