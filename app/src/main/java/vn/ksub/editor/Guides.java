package vn.ksub.editor;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

/** Vạch căn giữa hiện ra khi chữ đang kéo đã hít vào giữa. */
final class Guides {
    static void draw(Canvas canvas, Paint paint, View video, float cx, float cy) {
        int color = paint.getColor();
        paint.setColor(0xFFFFEB3B);
        paint.setStrokeWidth(3);
        float x = video.getLeft() + video.getWidth() / 2f, y = video.getTop() + video.getHeight() / 2f;
        if (cx == .5f) canvas.drawLine(x, video.getTop(), x, video.getBottom(), paint);
        if (cy == .5f) canvas.drawLine(video.getLeft(), y, video.getRight(), y, paint);
        paint.setColor(color);
    }
}
