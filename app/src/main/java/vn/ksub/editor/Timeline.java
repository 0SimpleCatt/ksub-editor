package vn.ksub.editor;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.net.Uri;
import android.os.SystemClock;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.GestureDetector;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.widget.OverScroller;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Timeline 3 rãnh, đầu đọc ở giữa. Vuốt để tua, chụm 2 ngón để thu/phóng, chạm để chọn clip. */
final class Timeline extends View {
    static final int NONE = 0, VIDEO = 1, TEXT = 2, AUDIO = 3;

    interface Listener {
        int position();
        boolean playing();
        void seek(int ms);
        void select(int track, int index);
        void change(int index, long start, long end);
        void cover();
    }

    private static final int PEAK_MS = 50;
    private static final float RULER = 20, VIDEO_TOP = 22, VIDEO_BOTTOM = 56, TEXT_TOP = 60, TEXT_BOTTOM = 87,
            AUDIO_TOP = 91, AUDIO_BOTTOM = 118;  // đơn vị dp
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint label = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final float density;
    private final Listener listener;
    private final OverScroller scroller;
    private final GestureDetector gestures;
    private final ScaleGestureDetector pinch;

    private List<long[]> cues = new ArrayList<>();
    private List<String> texts = new ArrayList<>();
    private long duration;
    private int track, selected;
    private float zoom = 32;             // dp mỗi giây
    private float shown;                 // vị trí đang vẽ (ms)
    private int lastPlayer = -1;
    private long lastPlayerAt;
    private boolean scrubbing, flinging, pinched;
    private int mode, dragged;           // mode: 0 không kéo, 1 dời, 2 kéo đầu, 3 kéo đuôi
    private long[] range;
    private float dragX;

    private final boolean voiced;  // chỉ hiện rãnh audio khi đã có thuyết minh
    private volatile float[] peaks = new float[0];
    private volatile boolean released;

    Timeline(Context context, Uri voice, Listener listener) {
        super(context);
        this.listener = listener;
        density = context.getResources().getDisplayMetrics().density;
        label.setTextSize(12 * density);
        label.setColor(0xFFFFFFFF);
        scroller = new OverScroller(context);
        gestures = new GestureDetector(context, new Gestures());
        pinch = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(ScaleGestureDetector d) {
                zoom = Math.max(6, Math.min(200, zoom * d.getScaleFactor()));
                invalidate();
                return true;
            }
        });
        voiced = voice != null;
        if (voiced) new Thread(() -> readPeaks(context, voice)).start();
    }

    void show(List<long[]> cues, List<String> texts, long duration, int track, int selected) {
        this.cues = cues;
        this.texts = texts;
        this.duration = Math.max(duration, 0);
        this.track = track;
        this.selected = selected;
        invalidate();
    }

    void release() { released = true; }

    private float perMs() { return zoom * density / 1000; }

    private float x(float ms) { return getWidth() / 2f + (ms - shown) * perMs(); }

    /** MediaPlayer chỉ báo vị trí thưa thớt nên nội suy theo đồng hồ để cuộn mượt. */
    private void follow() {
        if (flinging) {
            if (scroller.computeScrollOffset()) scrubTo(scroller.getCurrX() / perMs());
            else flinging = false;
            return;
        }
        if (scrubbing || mode != 0) return;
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

    private RectF row(float left, float top, float right, float bottom) {
        return new RectF(left, top * density, right, bottom * density);
    }

    private static String clock(long seconds) {
        return String.format(Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60);
    }

    private void frame(Canvas canvas, RectF area) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(3 * density);
        paint.setColor(0xFFFFFFFF);
        canvas.drawRoundRect(area, 4 * density, 4 * density, paint);
        paint.setStyle(Paint.Style.FILL);
    }

    private void box(Canvas canvas, RectF area, int color) {
        paint.setColor(color);
        canvas.drawRoundRect(area, 4 * density, 4 * density, paint);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        follow();
        float w = getWidth(), d = density;

        int[] steps = {1, 2, 5, 10, 15, 30, 60};
        int step = steps[steps.length - 1];
        for (int s : steps) if (s * zoom >= 48) { step = s; break; }
        paint.setColor(0xFF9AA0AD);
        paint.setTextSize(11 * d);
        long first = Math.max(0, (long) (shown - w / 2 / perMs()) / 1000 / step * step);
        for (long s = first; s * 1000 <= duration && x(s * 1000) < w; s += step)
            canvas.drawText(s % 60 == 0 || s == 0 ? clock(s) : s % 60 + "s", x(s * 1000), 14 * d, paint);

        RectF video = row(x(0), VIDEO_TOP, x(duration), VIDEO_BOTTOM);
        box(canvas, video, 0xFF00E5FF);
        if (track == VIDEO) frame(canvas, video);
        RectF cover = row(x(0) - 42 * d, VIDEO_TOP, x(0) - 7 * d, VIDEO_BOTTOM);
        box(canvas, cover, 0xFF2A2D36);
        paint.setColor(0xFFFFFFFF);
        paint.setTextSize(9 * d);
        canvas.drawText("Ảnh bìa", cover.left + 2 * d, cover.centerY() + 3 * d, paint);

        box(canvas, row(x(0), TEXT_TOP, x(duration), TEXT_BOTTOM), 0xFF353535);
        for (int i = 0; i < cues.size(); i++) {
            long[] cue = mode != 0 && i == dragged ? range : cues.get(i);
            float left = x(cue[0]) + d / 2, right = x(cue[1]) - d / 2;
            if (right < -20 * d || left > w + 20 * d) continue;
            RectF clip = row(left, TEXT_TOP, right, TEXT_BOTTOM);
            box(canvas, clip, 0xFFFF9800);
            CharSequence text = TextUtils.ellipsize(texts.get(i), label, Math.max(0, right - left - 10 * d), TextUtils.TruncateAt.END);
            canvas.drawText(text, 0, text.length(), left + 5 * d, (TEXT_TOP + 18) * d, label);
            if (track == TEXT && i == selected) {
                box(canvas, row(left - 14 * d, TEXT_TOP, left, TEXT_BOTTOM), 0xFFFFFFFF);
                box(canvas, row(right, TEXT_TOP, right + 14 * d, TEXT_BOTTOM), 0xFFFFFFFF);
                frame(canvas, clip);
            }
        }

        if (voiced) drawVoice(canvas);

        paint.setColor(0xFFFFFFFF);
        canvas.drawRect(w / 2 - d / 2, 0, w / 2 + d / 2, getHeight(), paint);
        paint.setColor(0xFF0F1014);
        canvas.drawRect(0, 0, 92 * d, RULER * d, paint);
        paint.setColor(0xFFFFFFFF);
        paint.setTextSize(12 * d);
        canvas.drawText(clock((long) shown / 1000) + " / " + clock(duration / 1000), 8 * d, 15 * d, paint);
        if (listener.playing() || flinging) postInvalidateOnAnimation();
    }

    private void drawVoice(Canvas canvas) {
        float w = getWidth(), d = density;
        RectF audio = row(x(0), AUDIO_TOP, x(duration), AUDIO_BOTTOM);
        box(canvas, audio, 0xFF00E5FF);
        paint.setColor(0xFF00808F);
        float[] wave = peaks;
        float middle = audio.centerY(), half = audio.height() / 2, gap = 3 * d;
        for (float px = Math.max(0, x(0)); px < Math.min(w, x(duration)); px += gap) {
            int i = (int) ((shown + (px - w / 2) / perMs()) / PEAK_MS);
            if (i < 0 || i >= wave.length) continue;
            float h = Math.max(d, wave[i] * half);
            canvas.drawRect(px, middle - h, px + 2 * d, middle + h, paint);
        }
        if (track == AUDIO) frame(canvas, audio);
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

    private float msAt(float px) { return shown + (px - getWidth() / 2f) / perMs(); }

    private int cueAt(float px) {
        float ms = msAt(px);
        for (int i = 0; i < cues.size(); i++)
            if (ms >= cues.get(i)[0] && ms < cues.get(i)[1]) return i;
        return -1;
    }

    private static boolean between(float v, float low, float high) { return v >= low && v <= high; }

    private void grab(int index, int how, float px) {
        dragged = index;
        mode = how;
        range = cues.get(index).clone();
        dragX = px;
        invalidate();
    }

    private final class Gestures extends GestureDetector.SimpleOnGestureListener {
        @Override
        public boolean onDown(MotionEvent e) {
            scroller.forceFinished(true);
            flinging = false;
            scrubbing = true;
            // tay nắm hai đầu của câu đang chọn
            if (track == TEXT && selected < cues.size() && between(e.getY(), TEXT_TOP * density, TEXT_BOTTOM * density)) {
                float left = x(cues.get(selected)[0]), right = x(cues.get(selected)[1]);
                if (between(e.getX(), left - 28 * density, left + 6 * density)) grab(selected, 2, e.getX());
                else if (between(e.getX(), right - 6 * density, right + 28 * density)) grab(selected, 3, e.getX());
            }
            return true;
        }

        @Override
        public boolean onScroll(MotionEvent from, MotionEvent to, float dx, float dy) {
            if (mode != 0 || pinched) return true;
            scrubTo(shown + dx / perMs());
            invalidate();
            return true;
        }

        @Override
        public boolean onFling(MotionEvent from, MotionEvent to, float vx, float vy) {
            if (mode != 0 || pinched) return true;
            flinging = true;
            scroller.fling((int) (shown * perMs()), 0, (int) -vx, 0, 0, (int) (duration * perMs()), 0, 0);
            postInvalidateOnAnimation();
            return true;
        }

        @Override
        public boolean onSingleTapUp(MotionEvent e) {
            float y = e.getY() / density, ms = msAt(e.getX());
            boolean inside = ms >= 0 && ms <= duration;
            if (between(y, VIDEO_TOP, VIDEO_BOTTOM) && between(e.getX(), x(0) - 42 * density, x(0) - 7 * density)) listener.cover();
            else if (inside && between(y, VIDEO_TOP, VIDEO_BOTTOM)) listener.select(VIDEO, 0);
            else if (between(y, TEXT_TOP, TEXT_BOTTOM) && cueAt(e.getX()) >= 0) listener.select(TEXT, cueAt(e.getX()));
            else if (voiced && inside && between(y, AUDIO_TOP, AUDIO_BOTTOM)) listener.select(AUDIO, 0);
            else listener.select(NONE, 0);
            return true;
        }

        @Override
        public void onLongPress(MotionEvent e) {
            int i = between(e.getY() / density, TEXT_TOP, TEXT_BOTTOM) ? cueAt(e.getX()) : -1;
            if (i < 0 || mode != 0 || pinched) return;
            listener.select(TEXT, i);
            grab(i, 1, e.getX());
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        getParent().requestDisallowInterceptTouchEvent(true);
        int action = e.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) pinched = false;
        pinch.onTouchEvent(e);
        if (action == MotionEvent.ACTION_POINTER_DOWN) {
            // chuyển sang chụm: bỏ thao tác một ngón đang dở
            pinched = true;
            mode = 0;
            MotionEvent cancel = MotionEvent.obtain(e);
            cancel.setAction(MotionEvent.ACTION_CANCEL);
            gestures.onTouchEvent(cancel);
            cancel.recycle();
        }
        if (!pinched) gestures.onTouchEvent(e);
        boolean done = action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL;
        if (mode != 0 && dragged < cues.size()) {
            range = Cues.drag(cues, dragged, mode, (long) ((e.getX() - dragX) / perMs()), duration);
            if (done) {
                long[] old = cues.get(dragged);
                mode = 0;
                if (action == MotionEvent.ACTION_UP && (range[0] != old[0] || range[1] != old[1]))
                    listener.change(dragged, range[0], range[1]);
            }
            invalidate();
        }
        if (done) {
            mode = 0;
            scrubbing = false;
            lastPlayer = -1;
        }
        return true;
    }
}
