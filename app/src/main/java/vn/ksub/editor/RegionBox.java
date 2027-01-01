package vn.ksub.editor;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.RectF;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.MotionEvent;
import android.view.View;

/** Khung chọn vùng phụ đề, lưu theo tỉ lệ so với hình video: trái, trên, phải, dưới. */
final class RegionBox extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final View video;
    private final float[] r = {.1f, .78f, .9f, .98f};
    private final float density;
    private int handle;  // 1 góc trên trái, 2 góc dưới phải, 3 kéo cả khung
    private float lastX, lastY;
    private Bitmap preview;
    boolean handles = true;
    Runnable changed, touched;
    int shape;  // xem trước vùng mờ: 0 kính lỏng, còn lại là chữ nhật

    void set(String saved) {
        String[] parts = saved.trim().split(" ");
        if (parts.length >= 4) for (int i = 0; i < 4; i++) r[i] = Float.parseFloat(parts[i]);
        invalidate();
    }

    void preview(Bitmap image) {
        preview = image;
        invalidate();
    }

    RegionBox(Context context, View video, String saved, int color) {
        super(context);
        this.video = video;
        density = context.getResources().getDisplayMetrics().density;
        paint.setColor(color);
        set(saved);
    }

    float[] region() {
        return r.clone();
    }

    private float x(float f) { return video.getLeft() + f * video.getWidth(); }

    private float y(float f) { return video.getTop() + f * video.getHeight(); }

    @Override
    protected void onDraw(Canvas canvas) {
        if (preview != null) drawGlass(canvas);
        if (!handles) return;
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2 * density);
        canvas.drawRect(x(r[0]), y(r[1]), x(r[2]), y(r[3]), paint);
        paint.setStyle(Paint.Style.FILL);
        canvas.drawCircle(x(r[0]), y(r[1]), 9 * density, paint);
        canvas.drawCircle(x(r[2]), y(r[3]), 9 * density, paint);
    }

    /** Xem trước kính lỏng (không có phần bẻ cong mép như video xuất ra). */
    private void drawGlass(Canvas canvas) {
        RectF area = new RectF(x(r[0]), y(r[1]), x(r[2]), y(r[3]));
        float radius = shape == 0 ? Math.min(area.width(), area.height()) * .3f : 0;
        Path shape = new Path();
        shape.addRoundRect(area, radius, radius, Path.Direction.CW);
        canvas.save();
        canvas.clipPath(shape);
        canvas.drawBitmap(preview, null, area, paint);
        if (shape == 0) canvas.drawColor(0x22FFFFFF);
        canvas.restore();
        if (shape != 0) return;
        Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
        rim.setStyle(Paint.Style.STROKE);
        rim.setStrokeWidth(1.5f * density);
        rim.setColor(0x99FFFFFF);
        canvas.drawPath(shape, rim);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (!handles || video.getWidth() == 0 || video.getHeight() == 0) return false;
        float near = 32 * density;
        if (e.getAction() == MotionEvent.ACTION_DOWN) {
            if (Math.hypot(e.getX() - x(r[0]), e.getY() - y(r[1])) < near) handle = 1;
            else if (Math.hypot(e.getX() - x(r[2]), e.getY() - y(r[3])) < near) handle = 2;
            else if (e.getX() > x(r[0]) && e.getX() < x(r[2]) && e.getY() > y(r[1]) && e.getY() < y(r[3])) handle = 3;
            else return false;  // chạm ngoài khung thì để lớp dưới (chữ) nhận
            if (touched != null) touched.run();
        } else if (e.getAction() == MotionEvent.ACTION_MOVE) {
            float dx = (e.getX() - lastX) / video.getWidth(), dy = (e.getY() - lastY) / video.getHeight();
            if (handle == 1) {
                r[0] = clamp(r[0] + dx, 0, r[2] - .05f);
                r[1] = clamp(r[1] + dy, 0, r[3] - .03f);
            } else if (handle == 2) {
                r[2] = clamp(r[2] + dx, r[0] + .05f, 1);
                r[3] = clamp(r[3] + dy, r[1] + .03f, 1);
            } else {
                dx = clamp(dx, -r[0], 1 - r[2]);
                dy = clamp(dy, -r[1], 1 - r[3]);
                r[0] += dx; r[2] += dx; r[1] += dy; r[3] += dy;
            }
            preview = null;
            invalidate();
        } else if (changed != null) {
            changed.run();
        }
        lastX = e.getX();
        lastY = e.getY();
        return true;
    }

    private static float clamp(float v, float low, float high) {
        return Math.max(low, Math.min(high, v));
    }
}
