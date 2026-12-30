package vn.ksub.editor;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.SystemClock;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.View;
import android.widget.OverScroller;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Timeline 3 rãnh (video, chữ, âm thanh), đầu đọc ở giữa. Vuốt để tua, chạm câu để sửa, giữ rồi kéo để dời. */
final class Timeline extends View {
    interface Listener {
        int position();
        boolean playing();
        void seek(int ms);
        void edit(int index);
        void move(int index, long newStart);
    }

    private static final int PEAK_MS = 50, DP_PER_SECOND = 64;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint label = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final float density;
    private final int accent;
    private final Listener listener;
    private final OverScroller scroller;
    private final GestureDetector gestures;

    private List<long[]> cues = new ArrayList<>();
    private List<String> texts = new ArrayList<>();
    private long duration;
    private float shown;                 // vị trí đang vẽ (ms)
    private int lastPlayer = -1;
    private long lastPlayerAt;
    private boolean scrubbing, flinging;
    private int dragged = -1;
    private long dragStart, dragOrigin;
    private float dragX;

    private final Map<Integer, Bitmap> thumbs = new HashMap<>();
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final MediaMetadataRetriever frames = new MediaMetadataRetriever();
    private volatile float[] peaks = new float[0];
    private volatile boolean released;

    Timeline(Context context, Uri video, int accent, Listener listener) {
        super(context);
        this.accent = accent;
        this.listener = listener;
        density = context.getResources().getDisplayMetrics().density;
        label.setTextSize(13 * density);
        scroller = new OverScroller(context);
        gestures = new GestureDetector(context, new Gestures());
        worker.execute(() -> {
            try { frames.setDataSource(context, video); } catch (Exception ignored) { }
        });
        new Thread(() -> readPeaks(context, video)).start();
    }

    void show(List<long[]> cues, List<String> texts, long duration) {
        this.cues = cues;
        this.texts = texts;
        this.duration = Math.max(duration, 0);
        invalidate();
    }

    void release() {
        released = true;
        worker.execute(() -> {
            try { frames.release(); } catch (Exception ignored) { }
        });
        worker.shutdown();
    }

    private float perMs() { return DP_PER_SECOND * density / 1000; }

    private float x(float ms) { return getWidth() / 2f + (ms - shown) * perMs(); }

    /** MediaPlayer chỉ báo vị trí thưa thớt nên nội suy theo đồng hồ để cuộn mượt. */
    private void follow() {
        if (flinging) {
            if (scroller.computeScrollOffset()) scrubTo(scroller.getCurrX() / perMs());
            else flinging = false;
            return;
        }
        if (scrubbing || dragged >= 0) return;
        int now = listener.position();
        long clock = SystemClock.uptimeMillis();
        if (now != lastPlayer) { lastPlayer = now; lastPlayerAt = clock; }
        if (!listener.playing()) { shown = now; return; }
        float guess = now + Math.min(300, clock - lastPlayerAt);
        // không giật lùi vì sai số nhỏ
        shown = guess < shown && shown - guess < 300 ? shown : guess;
    }

    private void scrubTo(float ms) {
        shown = Math.max(0, Math.min(duration, ms));
        listener.seek((int) shown);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        follow();
        float w = getWidth(), ruler = 20 * density;
        float videoTop = ruler, videoBottom = videoTop + 56 * density;
        float textTop = videoBottom + 6 * density, textBottom = textTop + 40 * density;
        float audioTop = textBottom + 6 * density, audioBottom = audioTop + 40 * density;

        paint.setColor(0xFF9AA0AD);
        paint.setTextSize(11 * density);
        long first = Math.max(0, (long) (shown - w / 2 / perMs()) / 1000);
        for (long s = first; s * 1000 <= duration && x(s * 1000) < w; s++)
            canvas.drawText(String.format(java.util.Locale.ROOT, "%02d:%02d", s / 60, s % 60), x(s * 1000), 13 * density, paint);

        drawFrames(canvas, videoTop, videoBottom);

        paint.setColor(0xFF22242C);
        canvas.drawRect(x(0), textTop, x(duration), textBottom, paint);
        label.setColor(0xFFFFFFFF);
        for (int i = 0; i < cues.size(); i++) {
            long start = i == dragged ? dragStart : cues.get(i)[0];
            long end = start + cues.get(i)[1] - cues.get(i)[0];
            float left = x(start) + density, right = x(end) - density;
            if (right < 0 || left > w) continue;
            paint.setColor(i == dragged ? 0xFFFFB03A : accent);
            canvas.drawRoundRect(new RectF(left, textTop, right, textBottom), 6 * density, 6 * density, paint);
            CharSequence text = TextUtils.ellipsize(texts.get(i), label, Math.max(0, right - left - 10 * density), TextUtils.TruncateAt.END);
            canvas.drawText(text, 0, text.length(), left + 5 * density, textTop + 25 * density, label);
        }

        paint.setColor(0xFF17313A);
        canvas.drawRect(x(0), audioTop, x(duration), audioBottom, paint);
        paint.setColor(0xFF4FD1C5);
        float[] wave = peaks;
        float middle = (audioTop + audioBottom) / 2, half = (audioBottom - audioTop) / 2, step = 3 * density;
        for (float px = Math.max(0, x(0)); px < Math.min(w, x(duration)); px += step) {
            int i = (int) ((shown + (px - w / 2) / perMs()) / PEAK_MS);
            if (i < 0 || i >= wave.length) continue;
            float h = Math.max(density, wave[i] * half);
            canvas.drawRect(px, middle - h, px + 2 * density, middle + h, paint);
        }

        paint.setColor(0xFFFFFFFF);
        canvas.drawRect(w / 2 - density, 0, w / 2 + density, getHeight(), paint);
        if (listener.playing() || flinging) postInvalidateOnAnimation();
    }

    private void drawFrames(Canvas canvas, float top, float bottom) {
        float tile = (bottom - top) * 16 / 9;
        long tileMs = Math.max(1, (long) (tile / perMs()));
        int first = (int) Math.max(0, (shown - getWidth() / 2f / perMs()) / tileMs);
        for (int i = first; i * tileMs < duration && x(i * tileMs) < getWidth(); i++) {
            RectF area = new RectF(x(i * tileMs), top, Math.min(x(duration), x((i + 1) * tileMs)), bottom);
            Bitmap image = thumbs.get(i);
            if (image != null) {
                canvas.drawBitmap(image, null, area, paint);
                continue;
            }
            paint.setColor(0xFF2A2D36);
            canvas.drawRect(area, paint);
            if (!thumbs.containsKey(i) && !released) load(i, i * tileMs, (int) tile, (int) (bottom - top));
        }
    }

    private void load(int index, long ms, int width, int height) {
        thumbs.put(index, null);  // đánh dấu đang tải
        worker.execute(() -> {
            // bỏ qua khung đã cuộn quá xa để khung đang xem được tải trước
            if (released || Math.abs(ms - shown) > 15000) {
                post(() -> thumbs.remove(index));
                return;
            }
            try {
                Bitmap full = frames.getFrameAtTime(ms * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
                if (full == null) return;
                Bitmap small = Bitmap.createScaledBitmap(full, width, height, true);
                post(() -> {
                    thumbs.put(index, small);
                    invalidate();
                });
            } catch (Exception ignored) { }
        });
    }

    /** Giải mã âm thanh một lượt, lấy biên độ lớn nhất mỗi 50ms. */
    private void readPeaks(Context context, Uri video) {
        MediaExtractor source = new MediaExtractor();
        MediaCodec codec = null;
        try {
            source.setDataSource(context, video, null);
            MediaFormat format = null;
            for (int i = 0; i < source.getTrackCount() && format == null; i++) {
                MediaFormat f = source.getTrackFormat(i);
                if (f.getString(MediaFormat.KEY_MIME).startsWith("audio/")) { format = f; source.selectTrack(i); }
            }
            if (format == null) return;
            codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME));
            codec.configure(format, null, null, 0);
            codec.start();
            float[] found = new float[(int) (format.getLong(MediaFormat.KEY_DURATION) / 1000 / PEAK_MS) + 1];
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            boolean fed = false;
            long redraw = 0;
            while (!released) {
                if (!fed) {
                    int in = codec.dequeueInputBuffer(5000);
                    if (in >= 0) {
                        int size = source.readSampleData(codec.getInputBuffer(in), 0);
                        fed = size < 0;
                        codec.queueInputBuffer(in, 0, Math.max(0, size), Math.max(0, source.getSampleTime()),
                                fed ? MediaCodec.BUFFER_FLAG_END_OF_STREAM : 0);
                        source.advance();
                    }
                }
                int out = codec.dequeueOutputBuffer(info, 5000);
                if (out < 0) continue;
                ByteBuffer raw = codec.getOutputBuffer(out);
                ShortBuffer pcm = raw.order(ByteOrder.nativeOrder()).asShortBuffer();
                int max = 0;
                while (pcm.hasRemaining()) max = Math.max(max, Math.abs(pcm.get()));
                int slot = (int) (info.presentationTimeUs / 1000 / PEAK_MS);
                if (slot >= 0 && slot < found.length) found[slot] = Math.max(found[slot], max / 32768f);
                codec.releaseOutputBuffer(out, false);
                if (SystemClock.uptimeMillis() - redraw > 500) {
                    redraw = SystemClock.uptimeMillis();
                    peaks = found;
                    postInvalidate();
                }
                if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break;
            }
            peaks = found;
            postInvalidate();
        } catch (Exception ignored) {
            // không đọc được âm thanh thì để rãnh trống
        } finally {
            if (codec != null) codec.release();
            source.release();
        }
    }

    private int cueAt(float px, float py) {
        float top = 82 * density;
        if (py < top || py > top + 40 * density) return -1;
        float ms = shown + (px - getWidth() / 2f) / perMs();
        for (int i = 0; i < cues.size(); i++)
            if (ms >= cues.get(i)[0] && ms < cues.get(i)[1]) return i;
        return -1;
    }

    private final class Gestures extends GestureDetector.SimpleOnGestureListener {
        @Override
        public boolean onDown(MotionEvent e) {
            scroller.forceFinished(true);
            flinging = false;
            scrubbing = true;
            return true;
        }

        @Override
        public boolean onScroll(MotionEvent from, MotionEvent to, float dx, float dy) {
            scrubTo(shown + dx / perMs());
            invalidate();
            return true;
        }

        @Override
        public boolean onFling(MotionEvent from, MotionEvent to, float vx, float vy) {
            flinging = true;
            scroller.fling((int) (shown * perMs()), 0, (int) -vx, 0, 0, (int) (duration * perMs()), 0, 0);
            postInvalidateOnAnimation();
            return true;
        }

        @Override
        public boolean onSingleTapUp(MotionEvent e) {
            int i = cueAt(e.getX(), e.getY());
            if (i >= 0) listener.edit(i);
            return true;
        }

        @Override
        public void onLongPress(MotionEvent e) {
            int i = cueAt(e.getX(), e.getY());
            if (i < 0) return;
            dragged = i;
            dragStart = dragOrigin = cues.get(i)[0];
            dragX = e.getX();
            performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
            invalidate();
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        getParent().requestDisallowInterceptTouchEvent(true);
        gestures.onTouchEvent(e);
        boolean done = e.getAction() == MotionEvent.ACTION_UP || e.getAction() == MotionEvent.ACTION_CANCEL;
        if (dragged >= 0) {
            long length = cues.get(dragged)[1] - cues.get(dragged)[0];
            long low = dragged > 0 ? cues.get(dragged - 1)[1] : 0;
            long high = (dragged + 1 < cues.size() ? cues.get(dragged + 1)[0] : duration) - length;
            dragStart = Math.max(low, Math.min(Math.max(low, high), dragOrigin + (long) ((e.getX() - dragX) / perMs())));
            if (done) {
                int index = dragged;
                dragged = -1;
                if (e.getAction() == MotionEvent.ACTION_UP && dragStart != dragOrigin) listener.move(index, dragStart);
            }
            invalidate();
        }
        if (done) {
            scrubbing = false;
            lastPlayer = -1;
        }
        return true;
    }
}
