package vn.ksub.editor;

import android.app.Activity;
import android.media.MediaPlayer;
import android.widget.SeekBar;
import java.util.function.IntConsumer;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.Typeface;
import android.content.res.ColorStateList;
import androidx.media3.transformer.Transformer;
import androidx.media3.transformer.ProgressHolder;
import android.widget.ProgressBar;
import android.provider.DocumentsContract;
import java.util.Set;
import java.util.Locale;
import java.util.HashSet;
import android.widget.HorizontalScrollView;
import android.media.MediaMetadataRetriever;
import android.graphics.Bitmap;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.VideoView;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public class MainActivity extends Activity {
    static { System.loadLibrary("ksub"); }

    private static native String checkSrt(String input);
    private static native String framesToSrt(String tsv, int stepMs);

    private static final int STEP_MS = 500, BATCH = 10;

    private static final int PICK_VIDEO = 1, OPEN_SRT = 2, SAVE_SRT = 3, SAVE_VIDEO = 4;
    private static final int ACCENT = 0xFFFF7A9E;
    private static final int BACK = 0xFF0F1014, CARD = 0xFF1E2028, TEXT = 0xFFF2F3F5, DIM = 0xFF9AA0AD;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private FrameLayout page;
    private LinearLayout tabs;
    private File project;          // dự án đang mở, null khi ở màn hình chính
    private EditText editor;
    private VideoView video;
    private TextView status;
    private SubtitleView subtitle;
    private RegionBox blurBox;
    private LinearLayout textPanel, blurPanel;
    private SeekBar sizeBar, blurBar;
    private boolean blurOn;
    private List<long[]> times = new ArrayList<>();
    private List<String> texts = new ArrayList<>();
    private boolean busy;
    private int blurRequest;
    private MediaPlayer player;
    private boolean seeking;
    private int wanted = -1;
    private volatile boolean stop;
    private Timeline timeline;
    private RegionBox box;
    private LinearLayout ocrPanel;
    private TextView clock;
    private ProgressBar bar;
    private Transformer exporting;
    private Button stopButton;
    private Uri exportTarget;
    private Button play;
    private int tab;
    private String pending;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (video == null) return;
            long t = video.getCurrentPosition();
            String now = "";
            for (int i = 0; i < times.size(); i++)
                if (t >= times.get(i)[0] && t < times.get(i)[1]) now = texts.get(i);
            subtitle.setText(now);
            boolean panel = editor.getVisibility() == View.VISIBLE || textPanel.getVisibility() == View.VISIBLE
                    || blurPanel.getVisibility() == View.VISIBLE || ocrPanel.getVisibility() == View.VISIBLE;
            timeline.setVisibility(panel ? View.GONE : View.VISIBLE);
            timeline.show(times, texts, video.getDuration());
            clock.setText(time(t) + " / " + time(video.getDuration()));
            play.setText(video.isPlaying() ? "❚❚" : "▶");
            ui.postDelayed(this, 50);
        }
    };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout root = column();
        root.setFitsSystemWindows(true);
        root.setBackgroundColor(BACK);
        page = new FrameLayout(this);
        root.addView(page, new LinearLayout.LayoutParams(-1, 0, 1));
        tabs = new LinearLayout(this);
        String[] names = {"✦\nChỉnh sửa", "▦\nCông cụ", "⚙\nHệ thống"};
        for (int i = 0; i < names.length; i++) {
            int index = i;
            tabs.addView(button(names[i], () -> showTab(index)), spaced(0, 1));
        }
        root.addView(tabs);
        setContentView(root);
        if (state != null) {
            pending = state.getString("pending");
            String open = state.getString("project");
            tab = state.getInt("tab");
            if (open != null) { openProject(new File(open)); return; }
        }
        showTab(tab);
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString("pending", pending);
        out.putInt("tab", tab);
        if (project != null) out.putString("project", project.getPath());
    }

    @Override
    protected void onPause() {
        persist();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (exporting != null) exporting.cancel();
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (busy) toast("Đang xử lý. Bấm Dừng nếu muốn thoát");
        else if (project != null) { persist(); showTab(tab); }
        else super.onBackPressed();
    }

    // ---------- Màn hình chính ----------

    private void showTab(int index) {
        if (busy) { toast("Đang xử lý, đợi xong đã"); return; }
        persist();
        closeEditor();
        tab = index;
        tabs.setVisibility(View.VISIBLE);
        for (int i = 0; i < tabs.getChildCount(); i++)
            style((Button) tabs.getChildAt(i), i == index ? 0x33FF7A9E : Color.TRANSPARENT, i == index ? ACCENT : DIM);
        LinearLayout list = column();
        list.setPadding(dp(16), dp(16), dp(16), dp(16));
        TextView title = label("Ksub Editor", 28);
        title.setTextColor(ACCENT);
        title.setTypeface(null, Typeface.BOLD);
        list.addView(title);
        if (index == 0) projectsTab(list);
        else if (index == 1) {
            list.addView(label("Công cụ phụ đề", 18));
            list.addView(button("Tạo dự án chỉ có SRT", () -> openProject(newProject("Phụ đề", null))));
        } else settingsTab(list);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(list);
        page.removeAllViews();
        page.addView(scroll);
    }

    private void projectsTab(LinearLayout list) {
        Button create = button("＋\nDự án mới\nQuét phụ đề · Dịch · Xuất video", this::pickVideo);
        style(create, ACCENT, BACK);
        create.setTextSize(17);
        create.setMinHeight(dp(150));
        list.addView(create, spaced(-1, 0));
        File[] all = new File(getFilesDir(), "projects").listFiles(File::isDirectory);
        if (all == null || all.length == 0) { list.addView(label("Chưa có dự án nào", 14)); return; }
        Arrays.sort(all, Collections.reverseOrder());
        list.addView(label("Dự án (" + all.length + ") · nhấn giữ để xoá", 14));
        for (File dir : all) {
            Button b = button(read(new File(dir, "name")), () -> openProject(dir));
            b.setOnLongClickListener(v -> {
                new AlertDialog.Builder(this).setMessage("Xoá dự án này? Video gốc trong máy vẫn còn.")
                        .setPositiveButton("Xoá", (d, w) -> { delete(dir); showTab(0); })
                        .setNegativeButton("Huỷ", null).show();
                return true;
            });
            b.setGravity(Gravity.CENTER_VERTICAL);
            b.setMinHeight(dp(64));
            list.addView(b, spaced(-1, 0));
        }
    }

    private void settingsTab(LinearLayout list) {
        SharedPreferences prefs = getSharedPreferences("settings", MODE_PRIVATE);
        list.addView(label("Gemini API Key " + (prefs.getString("key", "").isEmpty() ? "(chưa có)" : "(đã lưu)"), 16));
        EditText key = new EditText(this);
        key.setHint("Dán key mới; để trống nếu giữ key cũ");
        key.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        list.addView(key);
        list.addView(label("Model", 16));
        EditText model = new EditText(this);
        model.setSingleLine();
        model.setText(prefs.getString("model", Gemini.DEFAULT_MODEL));
        list.addView(model);
        TextView result = label("", 14);
        list.addView(button("Lưu và kiểm tra", () -> {
            String k = key.getText().toString().trim(), m = model.getText().toString().trim();
            if (!m.matches("[A-Za-z0-9._-]+")) { result.setText("Tên model không hợp lệ"); return; }
            SharedPreferences.Editor edit = prefs.edit().putString("model", m);
            if (!k.isEmpty()) edit.putString("key", k);
            edit.apply();
            key.setText("");
            result.setText("Đang kiểm tra…");
            String saved = prefs.getString("key", "");
            new Thread(() -> {
                String message;
                try { Gemini.test(saved, m); message = "✓ Kết nối thành công"; }
                catch (Exception e) { message = "✗ " + e.getMessage(); }
                String shown = message;
                ui.post(() -> result.setText(shown));
            }).start();
        }));
        list.addView(button("Xoá key", () -> { prefs.edit().remove("key").apply(); showTab(2); }));
        list.addView(result);
    }

    // ---------- Dự án ----------

    private File newProject(String name, Uri uri) {
        File dir = new File(new File(getFilesDir(), "projects"), String.valueOf(System.currentTimeMillis()));
        dir.mkdirs();
        write(new File(dir, "name"), name);
        if (uri != null) write(new File(dir, "video"), uri.toString());
        return dir;
    }

    private void openProject(File dir) {
        persist();
        closeEditor();
        project = dir;
        tabs.setVisibility(View.GONE);
        LinearLayout screen = column();

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(dp(4), dp(4), dp(4), dp(4));
        Button back = button("←", this::onBackPressed);
        style(back, Color.TRANSPARENT, TEXT);
        back.setTextSize(22);
        top.addView(back);
        TextView name = label(read(new File(dir, "name")), 14);
        name.setSingleLine();
        name.setVisibility(View.GONE);
        top.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        top.addView(button("+ Dự án mới", () -> { if (!busy) pickVideo(); }));
        top.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        Button out = button("Xuất", () -> { if (!busy) chooseExport(); });
        style(out, ACCENT, BACK);
        out.setTypeface(null, Typeface.BOLD);
        top.addView(out, spaced(-2, 0));
        screen.addView(top);

        editor = new EditText(this);
        editor.setHint("Nhập file SRT hoặc dán phụ đề vào đây");
        editor.setGravity(Gravity.TOP);
        editor.setText(read(new File(dir, "sub.srt")));

        String uri = read(new File(dir, "video"));
        if (!uri.isEmpty()) {
            FrameLayout stage = new FrameLayout(this);
            stage.setBackgroundColor(Color.BLACK);
            video = new VideoView(this);
            video.setOnErrorListener((p, a, c) -> { toast("Không phát được video này"); return true; });
            video.setOnPreparedListener(p -> {
                player = p;
                seeking = false;
                p.setOnSeekCompleteListener(done -> {
                    seeking = false;
                    if (wanted >= 0) seek(wanted);
                });
                video.seekTo(1);
            });
            video.setVideoURI(Uri.parse(uri));
            stage.addView(video, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
            String savedBlur = read(new File(dir, "blur"));
            blurOn = !savedBlur.isEmpty();
            blurBox = new RegionBox(this, video, savedBlur, Color.WHITE);
            blurBox.handles = false;
            blurBox.setVisibility(blurOn ? View.VISIBLE : View.GONE);
            blurBox.changed = () -> { saveBlur(); previewBlur(); };
            stage.addView(blurBox, new FrameLayout.LayoutParams(-1, -1));
            subtitle = new SubtitleView(this, video, read(new File(dir, "style")),
                    () -> write(new File(dir, "style"), subtitle.save()));
            stage.addView(subtitle, new FrameLayout.LayoutParams(-1, -1));
            box = new RegionBox(this, video, read(new File(dir, "region")), ACCENT);
            box.setVisibility(View.GONE);
            stage.addView(box, new FrameLayout.LayoutParams(-1, -1));
            screen.addView(stage, new LinearLayout.LayoutParams(-1, 0, 3));

            LinearLayout controls = new LinearLayout(this);
            controls.setGravity(Gravity.CENTER_VERTICAL);
            clock = label("", 13);
            clock.setTextColor(DIM);
            controls.addView(clock, new LinearLayout.LayoutParams(0, -2, 1));
            play = button("▶", () -> { if (video.isPlaying()) video.pause(); else video.start(); });
            style(play, Color.TRANSPARENT, TEXT);
            play.setTextSize(22);
            controls.addView(play);
            controls.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
            screen.addView(controls);
            timeline = new Timeline(this, Uri.parse(uri), ACCENT, new Timeline.Listener() {
                @Override public int position() { return video == null ? 0 : video.getCurrentPosition(); }
                @Override public boolean playing() { return video != null && video.isPlaying(); }
                @Override public void seek(int ms) { MainActivity.this.seek(ms); }
                @Override public void edit(int index) { editCue(index); }
                @Override public void move(int index, long start) { moveCue(index, start); }
            });
            screen.addView(timeline, new LinearLayout.LayoutParams(-1, dp(180)));
            editor.setVisibility(View.GONE);
        }
        screen.addView(editor, new LinearLayout.LayoutParams(-1, 0, 2));

        ocrPanel = column();
        ocrPanel.setBackground(rounded(CARD));
        ocrPanel.setPadding(dp(12), dp(8), dp(12), dp(8));
        ocrPanel.addView(label("Kéo khung trên video cho vừa đúng MỘT dòng phụ đề.", 14));
        RadioGroup engines = new RadioGroup(this);
        String[] engineNames = {"Gemini API (cần mạng, tốn hạn mức)", "OCR ONNX (chạy trên máy, không tốn hạn mức)"};
        SharedPreferences settings = getSharedPreferences("settings", MODE_PRIVATE);
        for (int i = 0; i < engineNames.length; i++) {
            RadioButton choice = new RadioButton(this);
            choice.setId(i + 1);
            choice.setText(engineNames[i]);
            engines.addView(choice);
        }
        engines.check(settings.getBoolean("onnx", false) ? 2 : 1);
        engines.setOnCheckedChangeListener((g, id) -> settings.edit().putBoolean("onnx", id == 2).apply());
        ocrPanel.addView(engines);
        Button start = button("✂ Bắt đầu", this::startOcr);
        style(start, ACCENT, BACK);
        ocrPanel.addView(start, spaced(-1, 0));
        ocrPanel.addView(button("Đóng", () -> showOcr(false)), spaced(-1, 0));
        ocrPanel.setVisibility(View.GONE);
        screen.addView(ocrPanel);

        if (video != null) {
            textPanel = panel("Kéo chữ trên video để đổi vị trí. Cỡ chữ:");
            sizeBar = slider(100, Math.round((subtitle.size - .025f) / .1f * 100), value -> {
                subtitle.size = .025f + value / 1000f;
                subtitle.invalidate();
                write(new File(dir, "style"), subtitle.save());
            });
            textPanel.addView(numbered(sizeBar));
            textPanel.addView(button("Đặt lại vị trí", () -> {
                subtitle.cx = .5f;
                subtitle.cy = .9f;
                sizeBar.setProgress(30);
                subtitle.invalidate();
                write(new File(dir, "style"), subtitle.save());
            }), spaced(-1, 0));
            textPanel.addView(button("Xong", this::closePanels), spaced(-1, 0));
            screen.addView(textPanel);

            blurPanel = panel("Kéo khung để di chuyển, kéo góc để đổi kích thước. Độ mờ:");
            String[] saved = read(new File(dir, "blur")).split(" ");
            blurBar = slider(100, saved.length == 5 ? Math.round(Float.parseFloat(saved[4]) * 100) : 60,
                    value -> { saveBlur(); previewBlur(); });
            blurPanel.addView(numbered(blurBar));
            blurPanel.addView(button("Xoá vùng mờ", () -> {
                blurOn = false;
                new File(dir, "blur").delete();
                closePanels();
            }), spaced(-1, 0));
            blurPanel.addView(button("Xong", this::closePanels), spaced(-1, 0));
            screen.addView(blurPanel);
        }

        status = label("", 13);
        screen.addView(status);
        bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setVisibility(View.GONE);
        screen.addView(bar);

        LinearLayout tools = new LinearLayout(this);
        if (video != null) {
            addAction(tools, "Tạo phụ đề", R.drawable.ic_scan, () -> showOcr(true));
            addAction(tools, "Kiểu chữ", R.drawable.ic_text, this::openText);
            addAction(tools, "Làm mờ", R.drawable.ic_blur, this::openBlur);
            addAction(tools, "Phụ đề", R.drawable.ic_subtitle, () -> {
                persist();
                showOcr(false);
                editor.setVisibility(editor.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
            });
        }
        addAction(tools, "Nhập SRT", R.drawable.ic_import, () -> startActivityForResult(
                new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), OPEN_SRT));
        addAction(tools, "Dịch", R.drawable.ic_translate, this::translate);
        stopButton = button("Dừng", () -> { if (!busy) return;
            stop = true;
            status.setText("Đang dừng…");
            if (exporting != null) {
                exporting.cancel();
                exportDone(new IOException("Đã dừng"), null);
            } });
        style(stopButton, Color.TRANSPARENT, ACCENT);
        stopButton.setCompoundDrawablesWithIntrinsicBounds(0, R.drawable.ic_stop, 0, 0);
        stopButton.setVisibility(View.GONE);
        tools.addView(stopButton);
        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setBackgroundColor(CARD);
        scroll.setFillViewport(true);
        tools.setGravity(Gravity.CENTER);
        scroll.addView(tools);
        screen.addView(scroll);

        page.removeAllViews();
        page.addView(screen);
        refreshCues();
        if (video != null) ui.post(tick);
    }

    private void addAction(LinearLayout bar, String text, int icon, Runnable action) {
        Button b = button(text, () -> { if (!busy) action.run(); });
        style(b, Color.TRANSPARENT, TEXT);
        b.setTextSize(12);
        b.setCompoundDrawablesWithIntrinsicBounds(0, icon, 0, 0);
        b.setCompoundDrawablePadding(dp(4));
        bar.addView(b, new LinearLayout.LayoutParams(dp(84), dp(76)));
    }

    private void showOcr(boolean on) {
        if (box == null) return;
        closePanels();
        if (on) { video.pause(); editor.setVisibility(View.GONE); }
        box.setVisibility(on ? View.VISIBLE : View.GONE);
        ocrPanel.setVisibility(on ? View.VISIBLE : View.GONE);
    }

    private void closePanels() {
        if (textPanel == null) return;
        textPanel.setVisibility(View.GONE);
        blurPanel.setVisibility(View.GONE);
        box.setVisibility(View.GONE);
        ocrPanel.setVisibility(View.GONE);
        subtitle.editing = false;
        subtitle.invalidate();
        blurBox.handles = false;
        blurBox.preview(null);
        blurBox.setVisibility(blurOn ? View.VISIBLE : View.GONE);
    }

    private void openText() {
        closePanels();
        video.pause();
        editor.setVisibility(View.GONE);
        subtitle.editing = true;
        subtitle.invalidate();
        textPanel.setVisibility(View.VISIBLE);
    }

    private void openBlur() {
        closePanels();
        video.pause();
        editor.setVisibility(View.GONE);
        blurOn = true;
        blurBox.handles = true;
        blurBox.setVisibility(View.VISIBLE);
        blurPanel.setVisibility(View.VISIBLE);
        saveBlur();
        previewBlur();
    }

    private float[] blurArea() {
        float[] r = blurBox.region();
        return new float[] {r[0], r[1], r[2], r[3], blurBar.getProgress() / 100f};
    }

    private void saveBlur() {
        if (!blurOn || project == null) return;
        float[] a = blurArea();
        write(new File(project, "blur"), a[0] + " " + a[1] + " " + a[2] + " " + a[3] + " " + a[4]);
    }

    /** Xem trước độ mờ trên khung hình đang dừng (gần đúng so với video xuất ra). */
    private void previewBlur() {
        if (project == null || blurBox == null) return;
        RegionBox target = blurBox;
        float[] area = blurArea();
        Uri uri = Uri.parse(read(new File(project, "video")));
        long at = video.getCurrentPosition();
        int request = ++blurRequest;
        new Thread(() -> {
            MediaMetadataRetriever source = new MediaMetadataRetriever();
            try {
                source.setDataSource(this, uri);
                Bitmap part = crop(source, at, area);
                if (part == null) return;
                // thu nhỏ rồi phóng to lại cho ra hiệu ứng mờ
                float frameHeight = part.getHeight() / Math.max(.01f, area[3] - area[1]);
                float shrink = Math.max(1, BlurEffect.radius(area[4]) * frameHeight);
                Bitmap small = Bitmap.createScaledBitmap(part, Math.max(1, (int) (part.getWidth() / shrink)),
                        Math.max(1, (int) (part.getHeight() / shrink)), true);
                ui.post(() -> {
                    if (request == blurRequest && target.handles) target.preview(small);
                });
            } catch (Exception e) {
                ui.post(() -> toast("Không xem trước được độ mờ"));
            } finally {
                try { source.release(); } catch (Exception ignored) { }
            }
        }).start();
    }

    private LinearLayout panel(String hint) {
        LinearLayout p = column();
        p.setBackground(rounded(CARD));
        p.setPadding(dp(12), dp(8), dp(12), dp(8));
        p.addView(label(hint, 14));
        p.setVisibility(View.GONE);
        return p;
    }

    /** Thanh kéo có số hiện phía trước. */
    private LinearLayout numbered(SeekBar s) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView number = label(String.valueOf(s.getProgress()), 16);
        row.addView(number, new LinearLayout.LayoutParams(dp(40), -2));
        row.addView(s, new LinearLayout.LayoutParams(0, -2, 1));
        s.setTag(number);
        return row;
    }

    private SeekBar slider(int max, int value, IntConsumer onChange) {
        SeekBar s = new SeekBar(this);
        s.setMax(max);
        s.setProgress(value);
        s.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int v, boolean fromUser) {
                if (bar.getTag() != null) ((TextView) bar.getTag()).setText(String.valueOf(v));
                if (fromUser) onChange.accept(v);
            }
            @Override public void onStartTrackingTouch(SeekBar bar) { }
            @Override public void onStopTrackingTouch(SeekBar bar) { }
        });
        return s;
    }

    private void pickVideo() {
        persist();
        startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("video/*"), PICK_VIDEO);
    }

    /** Tua chính xác; đang tua dở thì chỉ nhớ đích mới nhất để không dồn lệnh. */
    private void seek(int ms) {
        if (video == null) return;
        if (player == null) { video.seekTo(ms); return; }
        if (seeking) { wanted = ms; return; }
        seeking = true;
        wanted = -1;
        player.seekTo(ms, MediaPlayer.SEEK_CLOSEST);
    }

    private void editCue(int index) {
        if (busy || index >= texts.size()) return;
        video.pause();
        EditText input = new EditText(this);
        input.setText(texts.get(index));
        new AlertDialog.Builder(this).setTitle("Sửa câu").setView(input)
                .setPositiveButton("Lưu", (d, w) -> {
                    String value = input.getText().toString().replaceAll("\\s+", " ").trim();
                    if (value.isEmpty()) return;
                    texts.set(index, value);
                    writeCues();
                })
                .setNeutralButton("Xoá câu", (d, w) -> {
                    texts.remove(index);
                    times.remove(index);
                    writeCues();
                })
                .setNegativeButton("Huỷ", null).show();
    }

    private void moveCue(int index, long start) {
        if (busy || index >= times.size()) return;
        long[] old = times.get(index);
        times.set(index, new long[] {start, start + old[1] - old[0]});
        writeCues();
    }

    /** Ghi lại SRT từ danh sách câu sau khi sửa trên timeline. */
    private void writeCues() {
        if (editor == null) return;
        StringBuilder srt = new StringBuilder();
        for (int i = 0; i < times.size(); i++)
            srt.append(i + 1).append('\n').append(stamp(times.get(i)[0])).append(" --> ")
                    .append(stamp(times.get(i)[1])).append('\n').append(texts.get(i)).append("\n\n");
        editor.setText(srt);
        persist();
    }

    private static String stamp(long ms) {
        return String.format(Locale.ROOT, "%02d:%02d:%02d,%03d", ms / 3600000, ms / 60000 % 60, ms / 1000 % 60, ms % 1000);
    }

    private void startOcr() {
        if (busy) return;
        SharedPreferences prefs = getSharedPreferences("settings", MODE_PRIVATE);
        if (!prefs.getBoolean("onnx", false) && prefs.getString("key", "").isEmpty()) { toast("Chưa có Gemini API Key (tab Hệ thống)"); return; }
        if (editor.getText().toString().trim().isEmpty()) { runOcr(); return; }
        new AlertDialog.Builder(this).setMessage("Phụ đề hiện tại sẽ được thay bằng kết quả quét. Tiếp tục?")
                .setPositiveButton("Quét", (d, w) -> runOcr()).setNegativeButton("Huỷ", null).show();
    }

    private void runOcr() {
        SharedPreferences prefs = getSharedPreferences("settings", MODE_PRIVATE);
        String key = prefs.getString("key", ""), model = prefs.getString("model", Gemini.DEFAULT_MODEL);
        boolean onnx = prefs.getBoolean("onnx", false);
        File dir = project;
        String uri = read(new File(dir, "video"));
        float[] area = box.region();
        String box4 = area[0] + " " + area[1] + " " + area[2] + " " + area[3];
        write(new File(dir, "region"), box4);
        String region = box4 + (onnx ? " onnx" : " gemini");  // đổi engine thì quét lại từ đầu
        // ocr.tsv giữ các khung đã đọc để lần sau chạy tiếp, không tốn hạn mức lại
        File cache = new File(dir, "ocr.tsv");
        String old = read(cache);
        StringBuilder done = new StringBuilder(old.startsWith(region + "\n") ? old : region + "\n");
        closePanels();
        begin("Đang quét…");
        new Thread(() -> {
            MediaMetadataRetriever source = new MediaMetadataRetriever();
            OnnxOcr local = null;
            try {
                if (onnx) local = new OnnxOcr(this);
                source.setDataSource(this, Uri.parse(uri));
                long duration = Long.parseLong(source.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION));
                Set<Long> have = new HashSet<>();
                String[] lines = done.toString().split("\n");
                for (int i = 1; i < lines.length; i++) have.add(Long.parseLong(lines[i].split("\t", 2)[0]));
                List<Long> at = new ArrayList<>();
                List<Bitmap> images = new ArrayList<>();
                int batch = onnx ? 1 : BATCH;
                for (long t = 0; t < duration && !stop; t += STEP_MS) {
                    if (!have.contains(t)) {
                        Bitmap part = crop(source, t, area);
                        if (part != null) { at.add(t); images.add(part); }
                        long now = t;
                        ui.post(() -> progress("Đang quét", (int) (100 * now / duration)));
                    }
                    if (images.size() == batch || (t + STEP_MS >= duration && !images.isEmpty())) {
                        List<String> read = new ArrayList<>();
                        if (local != null) {
                            read.add(local.read(images.get(0)));
                        } else {
                            List<byte[]> jpegs = new ArrayList<>();
                            for (Bitmap image : images) jpegs.add(jpeg(image));
                            read = Gemini.ocr(key, model, jpegs);
                        }
                        for (int i = 0; i < read.size(); i++) done.append(at.get(i)).append('\t').append(read.get(i)).append('\n');
                        write(cache, done.toString());
                        at.clear();
                        images.clear();
                    }
                }
                if (stop) throw new IOException("Đã dừng. Bấm Bắt đầu để quét tiếp");
                String srt = framesToSrt(done.toString(), STEP_MS);
                if (srt.isEmpty()) throw new IOException("Không thấy phụ đề trong khung đã chọn");
                ui.post(() -> {
                    File current = new File(dir, "sub.srt");
                    if (current.exists()) write(new File(dir, "truoc-ocr.srt"), read(current));
                    new File(dir, "goc.srt").delete();
                    write(current, srt);
                    endJob("Quét xong. Bấm Dịch Gemini");
                    if (editor != null && dir.equals(project)) { editor.setText(srt); refreshCues(); }
                });
            } catch (Exception e) {
                ui.post(() -> endJob("Lỗi: " + e.getMessage()));
            } finally {
                try { source.release(); } catch (Exception ignored) { }
                try { if (local != null) local.close(); } catch (Exception ignored) { }
            }
        }).start();
    }

    /** Cắt vùng phụ đề của khung hình tại thời điểm ms. */
    private static Bitmap crop(MediaMetadataRetriever source, long ms, float[] area) {
        Bitmap frame = source.getFrameAtTime(ms * 1000, MediaMetadataRetriever.OPTION_CLOSEST);
        if (frame == null) return null;
        int x = (int) (area[0] * frame.getWidth()), y = (int) (area[1] * frame.getHeight());
        int w = Math.max(1, Math.min(frame.getWidth() - x, (int) ((area[2] - area[0]) * frame.getWidth())));
        int h = Math.max(1, Math.min(frame.getHeight() - y, (int) ((area[3] - area[1]) * frame.getHeight())));
        return Bitmap.createBitmap(frame, x, y, w, h);
    }

    private static byte[] jpeg(Bitmap part) {
        if (part.getWidth() > 640)
            part = Bitmap.createScaledBitmap(part, 640, Math.max(1, part.getHeight() * 640 / part.getWidth()), true);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        part.compress(Bitmap.CompressFormat.JPEG, 85, out);
        return out.toByteArray();
    }

    private static String time(long ms) {
        return String.format(Locale.ROOT, "%02d:%02d", ms / 60000, ms / 1000 % 60);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void begin(String message) {
        busy = true;
        stop = false;
        stopButton.setVisibility(View.VISIBLE);
        editor.setEnabled(false);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        status.setText(message);
    }

    private void progress(String what, int percent) {
        if (!busy || stop || status == null) return;
        status.setText(what + " " + percent + "%");
        bar.setProgress(percent);
        bar.setVisibility(View.VISIBLE);
    }

    private void chooseExport() {
        if (video == null) { export(); return; }
        new AlertDialog.Builder(this).setItems(new String[] {"Video MP4 có phụ đề", "File SRT"}, (d, which) -> {
            if (which == 1) { export(); return; }
            if (checked() == null) return;
            persist();
            startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("video/mp4").putExtra(Intent.EXTRA_TITLE, "ksub.mp4"), SAVE_VIDEO);
        }).show();
    }

    private File rendering() {
        return new File(getCacheDir(), "export.mp4");
    }

    private void exportVideo(Uri target) {
        if (video == null || busy || checked() == null) { discard(target); return; }
        refreshCues();
        Uri source = Uri.parse(read(new File(project, "video")));
        MediaMetadataRetriever info = new MediaMetadataRetriever();
        try {
            info.setDataSource(this, source);
            int w = Integer.parseInt(info.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH));
            int h = Integer.parseInt(info.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT));
            String turn = info.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION);
            if ("90".equals(turn) || "270".equals(turn)) { int swap = w; w = h; h = swap; }
            video.pause();
            closePanels();
            begin("Đang xuất video 0%");
            float[] style = {subtitle.cx, subtitle.cy, subtitle.size};
            exporting = Burner.start(this, source, rendering().getPath(), w, h, times, texts,
                    style, blurOn ? blurArea() : null, error -> exportDone(error, target));
            exportTarget = target;
            ui.post(exportTick);
        } catch (Exception e) {
            exportDone(e, target);
        } finally {
            try { info.release(); } catch (Exception ignored) { }
        }
    }

    private final Runnable exportTick = new Runnable() {
        @Override
        public void run() {
            if (exporting == null) return;
            ProgressHolder holder = new ProgressHolder();
            if (exporting.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE)
                progress("Đang xuất video", Math.min(99, holder.progress));
            ui.postDelayed(this, 500);
        }
    };

    /** Xuất xong thì chép sang nơi người dùng chọn; lỗi hoặc dừng thì xoá file dở. */
    private void exportDone(Exception error, Uri target) {
        Uri to = target != null ? target : exportTarget;
        exporting = null;
        if (error != null) {
            discard(to);
            rendering().delete();
            endJob("Lỗi xuất video: " + error.getMessage());
            return;
        }
        progress("Đang lưu file", 99);
        new Thread(() -> {
            String message = "Đã xuất video 100%";
            try (OutputStream out = getContentResolver().openOutputStream(to, "wt")) {
                Files.copy(rendering().toPath(), out);
            } catch (Exception e) {
                discard(to);
                message = "Lỗi lưu video: " + e.getMessage();
            }
            rendering().delete();
            String shown = message;
            ui.post(() -> endJob(shown));
        }).start();
    }

    private void discard(Uri uri) {
        if (uri == null) return;
        try { DocumentsContract.deleteDocument(getContentResolver(), uri); } catch (Exception ignored) { }
    }

    private void closeEditor() {
        ui.removeCallbacks(tick);
        if (video != null) video.stopPlayback();
        video = null;
        player = null;
        wanted = -1;
        if (timeline != null) timeline.release();
        timeline = null;
        box = null;
        blurBox = null;
        textPanel = null;
        editor = null;
        project = null;
    }

    private void persist() {
        if (project != null && editor != null) {
            write(new File(project, "sub.srt"), editor.getText().toString());
            refreshCues();
        }
    }

    /** Trả về SRT đã chuẩn hoá, hoặc null nếu lỗi. */
    private String checked() {
        String result = checkSrt(editor.getText().toString());
        if (!result.startsWith("OK\n")) { toast(result.substring(4)); return null; }
        if (result.length() == 3) { toast("Chưa có phụ đề"); return null; }
        return result.substring(3);
    }

    private void refreshCues() {
        times = new ArrayList<>();
        texts = new ArrayList<>();
        String result = checkSrt(editor.getText().toString());
        if (!result.startsWith("OK\n") || result.length() == 3) return;
        for (String block : result.substring(3).split("\n\n")) {
            String[] lines = block.split("\n", 3);
            String[] range = lines[1].split(" --> ");
            times.add(new long[] {millis(range[0]), millis(range[1])});
            texts.add(lines[2]);
        }
    }

    private static long millis(String stamp) {
        String[] p = stamp.split("[:,]");
        return Long.parseLong(p[0]) * 3600000 + Long.parseLong(p[1]) * 60000
                + Long.parseLong(p[2]) * 1000 + Long.parseLong(p[3]);
    }

    private void translate() {
        SharedPreferences prefs = getSharedPreferences("settings", MODE_PRIVATE);
        String key = prefs.getString("key", ""), model = prefs.getString("model", Gemini.DEFAULT_MODEL);
        if (key.isEmpty()) { toast("Chưa có Gemini API Key (tab Hệ thống)"); return; }
        String srt = checked();
        if (srt == null) return;
        String[] blocks = srt.split("\n\n");
        List<Integer> index = new ArrayList<>();
        List<String> source = new ArrayList<>();
        for (int i = 0; i < blocks.length; i++) {
            String text = blocks[i].split("\n", 3)[2];
            if (text.codePoints().anyMatch(c -> Character.UnicodeScript.of(c) == Character.UnicodeScript.HAN)) {
                index.add(i);
                source.add(text);
            }
        }
        if (source.isEmpty()) { toast("Không có câu tiếng Trung nào để dịch"); return; }
        persist();
        File backup = new File(project, "goc.srt");
        if (!backup.exists()) write(backup, srt);
        begin("Đang dịch " + source.size() + " câu…");
        File target = new File(project, "sub.srt");
        new Thread(() -> {
            try {
                List<String> vi = Gemini.translate(key, model, source,
                        done -> {
                            if (stop) throw new IllegalStateException("Đã dừng");
                            ui.post(() -> progress("Đang dịch", 100 * done / source.size()));
                        });
                for (int i = 0; i < vi.size(); i++) {
                    String[] lines = blocks[index.get(i)].split("\n", 3);
                    blocks[index.get(i)] = lines[0] + "\n" + lines[1] + "\n" + vi.get(i);
                }
                String out = String.join("\n\n", blocks) + "\n\n";
                ui.post(() -> {
                    write(target, out);
                    endJob("Dịch xong");
                    // Activity có thể đã được tạo lại trong lúc dịch
                    if (editor != null && target.getParentFile().equals(project)) { editor.setText(out); refreshCues(); }
                });
            } catch (Exception e) {
                ui.post(() -> endJob("Lỗi: " + e.getMessage()));
            }
        }).start();
    }

    private void endJob(String message) {
        busy = false;
        if (stopButton != null) stopButton.setVisibility(View.GONE);
        if (bar != null) bar.setVisibility(View.GONE);
        if (editor != null) editor.setEnabled(true);
        if (status != null) status.setText(message);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        toast(message);
    }

    private void export() {
        pending = checked();
        if (pending == null) return;
        startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/x-subrip").putExtra(Intent.EXTRA_TITLE, "ksub.srt"), SAVE_SRT);
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        if (result != RESULT_OK || data == null) return;
        Uri uri = data.getData();
        try {
            if (request == PICK_VIDEO) {
                getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                openProject(newProject(displayName(uri), uri));
            } else if (request == OPEN_SRT && editor != null) {
                try (InputStream in = getContentResolver().openInputStream(uri)) {
                    editor.setText(new String(readAll(in, 1_000_000), StandardCharsets.UTF_8));
                }
                persist();
            } else if (request == SAVE_VIDEO) {
                exportVideo(uri);
            } else if (request == SAVE_SRT) {
                try (OutputStream out = getContentResolver().openOutputStream(uri, "wt")) {
                    out.write(pending.getBytes(StandardCharsets.UTF_8));
                }
                toast("Đã lưu");
            }
        } catch (Exception e) {
            toast("Lỗi: " + e.getMessage());
        }
    }

    // ---------- Tiện ích ----------

    private String displayName(Uri uri) {
        try (Cursor c = getContentResolver().query(uri, new String[] {OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst() && c.getString(0) != null) return c.getString(0);
        }
        return "Video";
    }

    static byte[] readAll(InputStream in, int limit) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        for (int n; (n = in.read(chunk)) > 0; ) {
            buffer.write(chunk, 0, n);
            if (buffer.size() > limit) throw new IOException("File quá lớn");
        }
        return buffer.toByteArray();
    }

    private String read(File file) {
        try {
            return file.exists() ? new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8) : "";
        } catch (IOException e) {
            toast("Không đọc được: " + e.getMessage());
            return "";
        }
    }

    private void write(File file, String text) {
        try {
            File tmp = new File(file.getPath() + ".tmp");
            Files.write(tmp.toPath(), text.getBytes(StandardCharsets.UTF_8));
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            toast("Không lưu được: " + e.getMessage());
        }
    }

    private static void delete(File file) {
        File[] children = file.listFiles();
        if (children != null) for (File child : children) delete(child);
        file.delete();
    }

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private TextView label(String text, int size) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(size);
        t.setPadding(8, 16, 8, 8);
        return t;
    }

    private Button button(String text, Runnable action) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setStateListAnimator(null);
        b.setPadding(dp(14), dp(8), dp(14), dp(8));
        b.setMinWidth(dp(48));
        b.setMinimumWidth(dp(48));
        style(b, CARD, TEXT);
        b.setOnClickListener(v -> action.run());
        return b;
    }

    private void style(Button b, int fill, int text) {
        b.setTextColor(text);
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), rounded(fill), rounded(Color.WHITE)));
    }

    private GradientDrawable rounded(int fill) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(fill);
        shape.setCornerRadius(dp(14));
        return shape;
    }

    private LinearLayout.LayoutParams spaced(int width, float weight) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(width, -2, weight);
        p.setMargins(dp(4), dp(6), dp(4), dp(6));
        return p;
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }
}
