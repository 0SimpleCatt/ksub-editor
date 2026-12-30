package vn.ksub.editor;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.view.MotionEvent;
import android.view.View;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;

/** Dải thời gian có đầu đọc ở giữa; vuốt ngang để tua. */
final class Timeline extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float density;
    private final int accent;
    private final IntConsumer seek;
    private List<long[]> cues = new ArrayList<>();
    private long position, duration, dragFrom;
    private float downX;
    private boolean dragging;

    Timeline(Context context, int accent, IntConsumer seek) {
        super(context);
        this.accent = accent;
        this.seek = seek;
        density = context.getResources().getDisplayMetrics().density;
    }

    void show(List<long[]> cues, long position, long duration) {
        this.cues = cues;
        if (!dragging) this.position = position;
        this.duration = Math.max(duration, 0);
        invalidate();
    }

    private float perMs() {
        return 64 * density / 1000;  // 64dp cho mỗi giây
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float middle = getWidth() / 2f, h = getHeight();
        paint.setColor(Color.GRAY);
        paint.setTextSize(11 * density);
        long first = Math.max(0, (long) (position - middle / perMs()) / 1000);
        for (long s = first; s * 1000 <= duration && middle + (s * 1000 - position) * perMs() < getWidth(); s++)
            canvas.drawText(s + "s", middle + (s * 1000 - position) * perMs(), 12 * density, paint);
        paint.setColor(accent);
        for (long[] c : cues)
            canvas.drawRect(middle + (c[0] - position) * perMs() + density, h * .35f,
                    middle + (c[1] - position) * perMs() - density, h * .9f, paint);
        paint.setColor(Color.WHITE);
        canvas.drawRect(middle - density, 0, middle + density, h, paint);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (e.getAction() == MotionEvent.ACTION_DOWN) {
            downX = e.getX();
            dragFrom = position;
            dragging = true;
            getParent().requestDisallowInterceptTouchEvent(true);
        } else {
            position = Math.max(0, Math.min(duration, dragFrom + (long) ((downX - e.getX()) / perMs())));
            if (e.getAction() != MotionEvent.ACTION_MOVE) dragging = false;
            seek.accept((int) position);
            invalidate();
        }
        return true;
    }
}
