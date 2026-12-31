package vn.ksub.editor;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

/** Giữ app chạy khi ra ngoài trong lúc quét, dịch, xuất; công việc vẫn chạy ở MainActivity. */
public final class JobService extends Service {
    private static final int RUNNING = 1, DONE = 2;
    private PowerManager.WakeLock awake;

    static void start(Context context, String text) {
        context.startForegroundService(new Intent(context, JobService.class).putExtra("text", text));
    }

    static void progress(Context context, String text, int percent) {
        context.getSystemService(NotificationManager.class).notify(RUNNING, running(context, text, percent));
    }

    /** Dừng dịch vụ và báo kết quả. */
    static void finish(Context context, String message) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        // dừng bằng lệnh để không vượt trước lệnh khởi động
        try { context.startService(new Intent(context, JobService.class).setAction("stop")); }
        catch (IllegalStateException e) { context.stopService(new Intent(context, JobService.class)); }
        doneChannel(context);
        manager.notify(DONE, base(context, "done", message).setAutoCancel(true).build());
    }

    /** Kênh báo "đã xong": người dùng đổi hoặc tắt tiếng trong cài đặt của Android. */
    static void doneChannel(Context context) {
        context.getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel("done", "Đã xong", NotificationManager.IMPORTANCE_DEFAULT));
    }

    private static Notification.Builder base(Context context, String channel, String text) {
        PendingIntent open = PendingIntent.getActivity(context, 0, new Intent(context, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(context, channel).setSmallIcon(R.drawable.ic_scan)
                .setContentTitle("Ksub Editor").setContentText(text).setContentIntent(open);
    }

    private static Notification running(Context context, String text, int percent) {
        context.getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel("progress", "Đang xử lý", NotificationManager.IMPORTANCE_LOW));
        return base(context, "progress", text).setOngoing(true).setProgress(100, percent, percent < 0).build();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || "stop".equals(intent.getAction())) {
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
            return START_NOT_STICKY;
        }
        Notification note = running(this, intent.getStringExtra("text"), -1);
        if (Build.VERSION.SDK_INT >= 29) startForeground(RUNNING, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        else startForeground(RUNNING, note);
        if (awake == null) {
            // tắt màn hình thì CPU vẫn chạy
            awake = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ksub:job");
            awake.acquire(6 * 60 * 60 * 1000L);
        }
        return START_NOT_STICKY;
    }

    /** Android 15 giới hạn thời gian chạy nền, hết giờ phải tự dừng. */
    @Override
    public void onTimeout(int startId, int type) { stopSelf(); }

    @Override
    public void onDestroy() {
        if (awake != null && awake.isHeld()) awake.release();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}
