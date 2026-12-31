package vn.ksub.editor;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DownloadManager;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Environment;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import org.json.JSONObject;

/** Hỏi GitHub xem có bản mới không, tải về rồi mở màn hình cài của Android. */
final class Updater {
    private static final String REPO = "https://github.com/0SimpleCatt/ksub-editor/";
    private static final String LATEST = "https://api.github.com/repos/0SimpleCatt/ksub-editor/releases/latest";
    private static boolean downloading;

    /** asked: người dùng tự bấm thì báo cả khi không có gì mới hoặc lỗi mạng. */
    static void check(Activity activity, boolean asked) {
        new Thread(() -> {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(LATEST).openConnection();
                c.setConnectTimeout(15_000);
                c.setReadTimeout(15_000);
                JSONObject release;
                try (InputStream in = c.getInputStream()) {
                    release = new JSONObject(new String(MainActivity.readAll(in, 500_000), StandardCharsets.UTF_8));
                } finally {
                    c.disconnect();
                }
                String tag = release.getString("tag_name");
                int code = Integer.parseInt(tag.substring(1));
                activity.runOnUiThread(() -> {
                    if (activity.isFinishing() || activity.isDestroyed()) return;
                    if (code > BuildConfig.VERSION_CODE) offer(activity, tag, release.optString("name"), release.optString("body"));
                    else if (asked) toast(activity, "Bạn đang dùng bản mới nhất");
                });
            } catch (Exception e) {
                AppLog.add(activity, "Kiểm tra cập nhật lỗi: " + e);
                if (asked) activity.runOnUiThread(() -> toast(activity, "Không kiểm tra được, xem lại mạng"));
            }
        }).start();
    }

    private static void offer(Activity activity, String tag, String name, String notes) {
        new AlertDialog.Builder(activity).setTitle("Có bản mới: " + name).setMessage(notes)
                .setPositiveButton("Cập nhật", (d, w) -> download(activity, tag))
                .setNegativeButton("Để sau", null).show();
    }

    private static void download(Activity activity, String tag) {
        if (downloading) { toast(activity, "Đang tải rồi, đợi chút"); return; }
        DownloadManager manager = activity.getSystemService(DownloadManager.class);
        final long id;
        try {
            // địa chỉ tự dựng từ repo cố định, không lấy link từ câu trả lời
            id = manager.enqueue(new DownloadManager.Request(Uri.parse(REPO + "releases/download/" + tag + "/ksub.apk"))
                    .setTitle("Ksub Editor " + tag)
                    .setMimeType("application/vnd.android.package-archive")
                    .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                    .setDestinationInExternalFilesDir(activity, Environment.DIRECTORY_DOWNLOADS, "ksub-" + tag + ".apk"));
        } catch (RuntimeException e) {
            toast(activity, "Không tải được: " + e.getMessage());
            return;
        }
        downloading = true;
        ProgressBar bar = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        bar.setIndeterminate(true);  // quay vòng cho tới khi biết dung lượng
        TextView percent = new TextView(activity);
        percent.setText("Đang kết nối…");
        LinearLayout body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(20 * activity.getResources().getDisplayMetrics().density);
        body.setPadding(pad, pad / 2, pad, 0);
        body.addView(bar);
        body.addView(percent);
        AlertDialog progress = new AlertDialog.Builder(activity).setTitle("Đang tải bản mới").setView(body)
                .setCancelable(false)
                .setPositiveButton("Chạy nền", null)
                .setNegativeButton("Huỷ", (d, w) -> manager.remove(id))
                .show();
        new Thread(() -> {
            int status = 0;
            try {
                while (status != DownloadManager.STATUS_SUCCESSFUL && status != DownloadManager.STATUS_FAILED) {
                    Thread.sleep(300);
                    try (Cursor row = manager.query(new DownloadManager.Query().setFilterById(id))) {
                        if (row == null || !row.moveToFirst()) break;  // người dùng huỷ trong thông báo
                        status = row.getInt(row.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS));
                        long got = row.getLong(row.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR));
                        long total = row.getLong(row.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES));
                        if (total > 0) activity.runOnUiThread(() -> {
                            int done = (int) (100 * got / total);
                            bar.setIndeterminate(false);
                            bar.setProgress(done);
                            percent.setText(done + "%  (" + got / 1_000_000 + "/" + total / 1_000_000 + " MB)");
                        });
                    }
                }
            } catch (InterruptedException ignored) {
            } finally {
                downloading = false;
            }
            boolean ok = status == DownloadManager.STATUS_SUCCESSFUL;
            activity.runOnUiThread(() -> {
                if (!activity.isDestroyed()) progress.dismiss();
                if (!ok) { toast(activity, "Chưa tải được bản mới"); return; }
                try {
                    activity.startActivity(new Intent(Intent.ACTION_VIEW)
                            .setDataAndType(manager.getUriForDownloadedFile(id), "application/vnd.android.package-archive")
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK));
                } catch (RuntimeException e) {
                    toast(activity, "Đã tải xong. Bấm vào thông báo tải để cài");
                }
            });
        }).start();
    }

    private static void toast(Activity activity, String message) {
        Toast.makeText(activity, message, Toast.LENGTH_LONG).show();
    }
}
