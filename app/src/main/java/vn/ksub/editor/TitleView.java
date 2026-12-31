package vn.ksub.editor;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.widget.VideoView;

/** Tiêu đề trên video: kéo để dời, kéo nút tròn để phóng to, có thể nảy kiểu logo DVD. */
final class TitleView extends android.view.View {
    static final float SPEED_X = .12f, SPEED_Y = .17f;  // phần khung hình mỗi giây
    static final String[] FONTS = {"sans-serif", "sans-serif-black", "sans-serif-condensed", "serif", "monospace", "casual", "cursive"};
    static final String[] FONT_NAMES = {"Thường", "Đậm", "Hẹp", "Có chân", "Đều", "Vui", "Viết tay"};

    private final VideoView video;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float density;
    private final Runnable changed;
    private final RectF shown = new RectF();
    String text = "";
    float cx, cy, size;
    boolean bounce, selected;
    int font, fade, speed;  // fade: độ mờ 0..90, speed: % tốc độ nảy
    private Bitmap image;
    private String imageKey = "";
    private boolean resizing, dragging;
    private float rawX, rawY;
    private float lastX, lastY;

    TitleView(Context context, VideoView video, String saved, Runnable changed) {
        super(context);
        this.video = video;
        this.changed = changed;
        density = context.getResources().getDisplayMetrics().density;
        reset();
        String[] lines = saved.split("\n", 2);
        if (lines.length == 2) {
            String[] p = lines[0].split(" ");
            cx = Float.parseFloat(p[0]);
            cy = Float.parseFloat(p[1]);
            size = Float.parseFloat(p[2]);
            bounce = p[3].equals("1");
            if (p.length == 7) {  // bản cũ chỉ lưu 4 số
                font = Integer.parseInt(p[4]);
                fade = Integer.parseInt(p[5]);
                speed = Integer.parseInt(p[6]);
            }
            text = lines[1].trim();
        }
    }

    void reset() {
        cx = .5f;
        cy = .2f;
        size = .07f;
        bounce = false;
        font = 0;
        fade = 0;
        speed = 100;
        invalidate();
    }

    String save() { return cx + " " + cy + " " + size + " " + (bounce ? 1 : 0) + " " + font + " " + fade + " " + speed + "\n" + text; }

    /** Chữ trắng viền đen; dùng chung cho xem trước và xuất video. */
    static Bitmap render(String text, float px, int frameWidth, int font, int fade) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setTextSize(px);
        p.setTypeface(Typeface.create(FONTS[font], Typeface.NORMAL));
        p.setTextAlign(Paint.Align.CENTER);
        p.setFakeBoldText(true);
        p.setStrokeWidth(px * .16f);
        p.setStrokeJoin(Paint.Join.ROUND);
        String[] lines = Burner.wrap(text, Burner.perLine(frameWidth, px)).split("\n");
        float width = 1;
        for (String line : lines) width = Math.max(width, p.measureText(line));
        float height = lines.length * p.getFontSpacing();
        Bitmap out = Bitmap.createBitmap((int) Math.ceil(width + px * .2f), (int) Math.ceil(height + px * .2f), Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(out);
        for (int i = 0; i < lines.length; i++) {
            float y = px * .1f + i * p.getFontSpacing() - p.ascent();
            p.setStyle(Paint.Style.STROKE);
            p.setColor(Color.BLACK);
            canvas.drawText(lines[i], out.getWidth() / 2f, y, p);
            p.setStyle(Paint.Style.FILL);
            p.setColor(Color.WHITE);
            canvas.drawText(lines[i], out.getWidth() / 2f, y, p);
        }
        // làm mờ cả chữ lẫn viền một lượt, tránh viền đen lộ qua chữ
        canvas.drawColor(Color.argb(255 * (100 - fade) / 100, 0, 0, 0), PorterDuff.Mode.DST_IN);
        return out;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        shown.setEmpty();
        float w = video.getWidth(), h = video.getHeight();
        if (dragging) Guides.draw(canvas, paint, video, cx, cy);
        if (text.isEmpty() || w == 0 || h == 0) return;
        String key = font + "|" + fade + "|" + size + "|" + w + "|" + h + "|" + text;
        if (!key.equals(imageKey)) {
            image = render(text, size * h, (int) w, font, fade);
            imageKey = key;
        }
        float x = cx, y = cy;
        if (bounce) {
            float seconds = video.getCurrentPosition() / 1000f;
            x = Cues.bounce(cx, image.getWidth() / 2f / w, SPEED_X * speed / 100f, seconds);
            y = Cues.bounce(cy, image.getHeight() / 2f / h, SPEED_Y * speed / 100f, seconds);
            if (video.isPlaying()) postInvalidateOnAnimation();
        }
        float left = video.getLeft() + x * w - image.getWidth() / 2f, top = video.getTop() + y * h - image.getHeight() / 2f;
        shown.set(left, top, left + image.getWidth(), top + image.getHeight());
        canvas.drawBitmap(image, left, top, null);
        if (selected) {
            paint.setColor(0xFF00E5FF);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2 * density);
            canvas.drawRect(shown, paint);
            paint.setStyle(Paint.Style.FILL);
            canvas.drawCircle(shown.right, shown.bottom, 9 * density, paint);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        float w = video.getWidth(), h = video.getHeight();
        float centerX = video.getLeft() + cx * w, centerY = video.getTop() + cy * h;
        if (e.getAction() == MotionEvent.ACTION_DOWN) {
            resizing = selected && Math.hypot(e.getX() - shown.right, e.getY() - shown.bottom) < 24 * density;
            if (!resizing && !shown.contains(e.getX(), e.getY())) return false;
            getParent().requestDisallowInterceptTouchEvent(true);
            rawX = cx;
            rawY = cy;
        } else if (e.getAction() == MotionEvent.ACTION_MOVE) {
            if (resizing) {
                // đang nảy thì tâm chữ không phải cx, cy
                float mx = bounce ? shown.centerX() : centerX, my = bounce ? shown.centerY() : centerY;
                double before = Math.max(1, Math.hypot(lastX - mx, lastY - my));
                size = Math.max(.025f, Math.min(.2f, (float) (size * Math.hypot(e.getX() - mx, e.getY() - my) / before)));
            } else if (!bounce) {
                rawX += (e.getX() - lastX) / w;
                rawY += (e.getY() - lastY) / h;
                cx = Cues.snap(rawX);
                cy = Cues.snap(rawY);
                dragging = true;
            }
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
