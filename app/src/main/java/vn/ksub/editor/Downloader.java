package vn.ksub.editor;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import com.yausername.ffmpeg.FFmpeg;
import com.yausername.youtubedl_android.YoutubeDL;
import com.yausername.youtubedl_android.YoutubeDLRequest;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Tải video bằng yt-dlp (Douyin, Bilibili, TikTok, YouTube…) rồi đưa vào thư mục Movies/Ksub. */
final class Downloader {
    /** Lấy đường link đầu tiên trong đoạn chia sẻ dán vào (Douyin hay kèm cả chữ), null nếu không có. */
    static String link(String pasted) {
        Matcher m = Pattern.compile("https?://[\\x21-\\x7E]+").matcher(pasted);
        return m.find() ? m.group() : null;
    }

    static final class Video {
        final Uri uri;
        final String name;
        Video(Uri uri, String name) { this.uri = uri; this.name = name; }
    }

    static Video download(Context context, String url, IntConsumer percent, BooleanSupplier stop) throws Exception {
        YoutubeDL dl = YoutubeDL.getInstance();
        dl.init(context);
        FFmpeg.getInstance().init(context);
        // các trang đổi liên tục nên cần yt-dlp mới; không cập nhật được thì dùng bản kèm theo
        try { dl.updateYoutubeDL(context, YoutubeDL.UpdateChannel._STABLE); } catch (Exception ignored) { }
        File dir = new File(context.getCacheDir(), "download");
        clear(dir);
        dir.mkdirs();
        try {
            YoutubeDLRequest request = new YoutubeDLRequest(url);
            request.addOption("--no-playlist");
            request.addOption("-f", "bv*+ba/b");
            request.addOption("-S", "vcodec:h264,res:1080,acodec:m4a");
            request.addOption("--merge-output-format", "mp4");
            request.addOption("-o", new File(dir, "%(title).60B [%(id)s].%(ext)s").getPath());
            if (stop.getAsBoolean()) throw new IOException("Đã dừng");
            dl.execute(request, "ksub", (progress, eta, line) -> {
                if (stop.getAsBoolean()) dl.destroyProcessById("ksub");
                else percent.accept(Math.max(0, Math.round(progress)));
                return kotlin.Unit.INSTANCE;
            });
            File[] files = dir.listFiles((d, n) -> !n.endsWith(".part") && !n.endsWith(".ytdl"));
            if (files == null || files.length == 0) throw new IOException("Không tải được video từ link này");
            File file = files[0];
            for (File f : files) if (f.length() > file.length()) file = f;
            String type = file.getName().endsWith(".webm") ? "video/webm" : "video/mp4";
            return new Video(save(context, file, type), file.getName());
        } finally {
            clear(dir);
        }
    }

    static Uri save(Context context, File file, String type) throws IOException {
        boolean audio = type.startsWith("audio/");
        String folder = audio ? Environment.DIRECTORY_MUSIC : Environment.DIRECTORY_MOVIES;
        if (Build.VERSION.SDK_INT < 29) {
            File target = new File(context.getExternalFilesDir(folder), file.getName());
            Files.copy(file.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
            return Uri.fromFile(target);
        }
        ContentResolver resolver = context.getContentResolver();
        ContentValues values = new ContentValues();
        values.put(MediaStore.MediaColumns.DISPLAY_NAME, file.getName());
        values.put(MediaStore.MediaColumns.MIME_TYPE, type);
        values.put(MediaStore.MediaColumns.RELATIVE_PATH, folder + "/Ksub");
        Uri uri = resolver.insert(audio ? MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
                : MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values);
        if (uri == null) throw new IOException("Không lưu được file vào máy");
        try (OutputStream out = resolver.openOutputStream(uri)) {
            Files.copy(file.toPath(), out);
        } catch (IOException e) {
            resolver.delete(uri, null, null);
            throw e;
        }
        return uri;
    }

    private static void clear(File dir) {
        File[] files = dir.listFiles();
        if (files != null) for (File f : files) f.delete();
    }
}
