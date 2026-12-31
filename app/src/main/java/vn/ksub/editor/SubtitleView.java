package vn.ksub.editor;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.view.MotionEvent;
import android.view.View;

/** Phụ đề trên khung xem trước; chạm vào chữ để kéo đi. */
final class SubtitleView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final View video;
    private final Runnable changed;
    float cx = .5f, cy = .9f, size = .055f;  // tâm chữ và cỡ chữ theo tỉ lệ khung hình
    private float rawX, rawY;  // vị trí theo ngón tay, trước khi hít vào giữa
    private boolean dragging;
    boolean editing, selected;  // selected: vẽ khung quanh chữ
    private String text = "";
    private float halfWidth, halfHeight, lastX, lastY;

    SubtitleView(Context context, View video, String saved, Runnable changed) {
        super(context);
        this.video = video;
        this.changed = changed;
        String[] p = saved.trim().split(" ");
        if (p.length == 3) {
            cx = Float.parseFloat(p[0]);
            cy = Float.parseFloat(p[1]);
            size = Float.parseFloat(p[2]);
        }
    }

    String save() { return cx + " " + cy + " " + size; }

    void setText(String value) {
        if (!value.equals(text)) { text = value; invalidate(); }
    }

    private String shown() { return text.isEmpty() && editing ? "Chữ mẫu" : text; }

    @Override
    protected void onDraw(Canvas canvas) {
        halfWidth = halfHeight = 0;
        if (dragging) Guides.draw(canvas, paint, video, cx, cy);
        if (shown().isEmpty() || video.getHeight() == 0) return;
        float px = size * video.getHeight();
        paint.setTextSize(px);
        paint.setTextAlign(Paint.Align.CENTER);
        String[] lines = Burner.wrap(shown(), Burner.perLine(video.getWidth(), px)).split("\n");
        for (String line : lines) halfWidth = Math.max(halfWidth, paint.measureText(line) / 2);
        float lineHeight = paint.getFontSpacing();
        halfHeight = lines.length * lineHeight / 2;
        float x = video.getLeft() + cx * video.getWidth(), top = video.getTop() + cy * video.getHeight() - halfHeight;
        for (int i = 0; i < lines.length; i++) {
            float w = paint.measureText(lines[i]) / 2, y = top + i * lineHeight;
            paint.setColor(0xA0000000);
            canvas.drawRect(x - w, y, x + w, y + lineHeight, paint);
            paint.setColor(Color.WHITE);
            canvas.drawText(lines[i], x, y - paint.ascent(), paint);
        }
        if (selected) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2 * getResources().getDisplayMetrics().density);
            paint.setColor(0xFF00E5FF);
            canvas.drawRect(x - halfWidth, top, x + halfWidth, top + 2 * halfHeight, paint);
            paint.setStyle(Paint.Style.FILL);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (video.getWidth() == 0 || video.getHeight() == 0) return false;
        if (e.getAction() == MotionEvent.ACTION_DOWN) {
            float dx = e.getX() - video.getLeft() - cx * video.getWidth();
            float dy = e.getY() - video.getTop() - cy * video.getHeight();
            float slack = 24 * getResources().getDisplayMetrics().density;
            if (halfWidth == 0 || Math.abs(dx) > halfWidth + slack || Math.abs(dy) > halfHeight + slack) return false;
            getParent().requestDisallowInterceptTouchEvent(true);
            rawX = cx;
            rawY = cy;
        } else if (e.getAction() == MotionEvent.ACTION_MOVE) {
            rawX += (e.getX() - lastX) / video.getWidth();
            rawY += (e.getY() - lastY) / video.getHeight();
            cx = Cues.snap(rawX);
            cy = Cues.snap(rawY);
            dragging = true;
            invalidate();
        } else {
            dragging = false;
            invalidate();
            changed.run();
        }
        lastX = e.getX();
        lastY = e.getY();
        return true;
    }
}
