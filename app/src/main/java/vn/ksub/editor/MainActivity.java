package vn.ksub.editor;

import android.Manifest;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.os.Build;
import android.media.MediaPlayer;
import android.widget.SeekBar;
import java.util.function.IntConsumer;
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
import android.view.ViewGroup;
import android.graphics.Rect;
import android.graphics.Canvas;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Context;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.RadioGroup;
import android.widget.RadioButton;
import android.widget.NumberPicker;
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
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public class MainActivity extends Activity {
    static { System.loadLibrary("ksub"); }

    private static native String checkSrt(String input);
    private static native String framesToSrt(String tsv, int stepMs);


    private static final int PICK_VIDEO = 1, OPEN_SRT = 2, SAVE_SRT = 3, SAVE_VIDEO = 4, SAVE_COVER = 5, PICK_SRT = 6, PICK_MUSIC = 7;
    private static final int ACCENT = 0xFF4FC3F7;
    private static final int ON_ACCENT = 0xFF0F1014;  // chữ trên nền xanh, đọc được ở cả hai chế độ
    private static int BACK, CARD, TEXT, DIM;  // đặt theo chế độ sáng/tối trong onCreate

    private final Handler ui = new Handler(Looper.getMainLooper());
    private FrameLayout page;
    private LinearLayout tabs;
    private File project;          // dự án đang mở, null khi ở màn hình chính
    private EditText editor;
    private VideoView video;
    private TextView status;
    private SubtitleView subtitle;
    private TitleView title;
    private RegionBox blurBox;  // vùng đang chọn
    private final List<RegionBox> blurs = new ArrayList<>();
    private int blurType = 1;
    private View blurStrength;
    private LinearLayout textPanel, blurPanel, titlePanel;
    private EditText titleText;
    private SeekBar titleSize, titleFade, titleSpeed;
    private SeekBar sizeBar, blurBar;
    private List<long[]> times = new ArrayList<>();
    private List<String> texts = new ArrayList<>();
    private boolean busy;
    private int notified;
    private int blurRequest;
    private MediaPlayer player;
    private MediaPlayer narrator, music;  // thuyết minh và nhạc nền phát khớp theo video
    private boolean seeking;
    private int wanted = -1;
    private volatile boolean stop;
    private Timeline timeline;
    private RegionBox box;
    private LinearLayout ocrPanel;
    private EditText cueText;
    private LinearLayout menuRow;
    private String menu = "main";
    private int track, selected;  // clip đang chọn trên timeline
    private final ArrayDeque<String> undo = new ArrayDeque<>(), redo = new ArrayDeque<>();
    private ProgressBar bar;
    private Transformer exporting;
    private Button stopButton;
    private Dialog jobDialog;  // bảng log khi đang quét, dịch, xuất
    private TextView jobTitle, jobState, jobLog;
    private ProgressBar jobBar;
    private Button jobCancel, jobHide;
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
            subtitle.selected = track == Timeline.TEXT && selected < times.size()
                    && t >= times.get(selected)[0] && t < times.get(selected)[1];
            subtitle.setText(now);
            title.invalidate();
            boolean panel = editor.getVisibility() == View.VISIBLE || textPanel.getVisibility() == View.VISIBLE
                    || titlePanel.getVisibility() == View.VISIBLE
                    || blurPanel.getVisibility() == View.VISIBLE || ocrPanel.getVisibility() == View.VISIBLE;
            timeline.setVisibility(panel ? View.GONE : View.VISIBLE);
            timeline.show(times, texts, video.getDuration(), track, selected);
            play.setText(video.isPlaying() ? "❚❚" : "▶");
            follow(narrator, (int) t, false);
            follow(music, (int) t, true);
            ui.postDelayed(this, 50);
        }
    };

    @Override
    protected void onCreate(Bundle state) {
        boolean light = getSharedPreferences("settings", MODE_PRIVATE).getBoolean("light", false);
        setTheme(light ? R.style.KsubLight : R.style.Ksub);
        BACK = light ? 0xFFF1F3F7 : 0xFF0F1014;
        CARD = light ? 0xFFFFFFFF : 0xFF1E2028;
        TEXT = light ? 0xFF1A1C22 : 0xFFF2F3F5;
        DIM = light ? 0xFF5F6673 : 0xFF9AA0AD;
        super.onCreate(state);
        Thread.UncaughtExceptionHandler system = Thread.getDefaultUncaughtExceptionHandler();
        if (!(system instanceof Crash)) Thread.setDefaultUncaughtExceptionHandler(new Crash(getApplicationContext(), system));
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
        if (state == null) Updater.check(this, false);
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
        if (exporting != null) {
            exporting.cancel();
            JobService.finish(this, "Đã dừng xuất video");
        }
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (busy) toast("Đang xử lý. Bấm Dừng nếu muốn thoát");
        else if (project != null && !menu.equals("main")) select(Timeline.NONE, 0);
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
            style((Button) tabs.getChildAt(i), i == index ? 0x334FC3F7 : Color.TRANSPARENT, i == index ? ACCENT : DIM);
        LinearLayout list = column();
        list.setPadding(dp(16), dp(16), dp(16), dp(16));
        TextView title = label("Ksub Editor", 28);
        title.setTextColor(ACCENT);
        title.setTypeface(null, Typeface.BOLD);
        list.addView(title);
        if (index == 0) projectsTab(list);
        else if (index == 1) {
            list.addView(label("Công cụ", 18));
            list.addView(button("Tải video (Douyin, Bilibili, TikTok, YouTube)", this::askLink));
            list.addView(button("Mở file SRT để sửa", () -> startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), PICK_SRT)));
        } else settingsTab(list);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(list);
        page.removeAllViews();
        page.addView(scroll);
    }

    private void projectsTab(LinearLayout list) {
        Button create = button("＋\nDự án mới\nQuét phụ đề · Dịch · Xuất video", this::pickVideo);
        style(create, ACCENT, ON_ACCENT);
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
        list.addView(button("Lấy API key (mở Google AI Studio)", () -> {
            try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com/apikey"))); }
            catch (android.content.ActivityNotFoundException e) { toast("Máy không có trình duyệt"); }
        }));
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

        list.addView(button("Âm báo khi xong việc", () -> {
            JobService.doneChannel(this);
            startActivity(new Intent(android.provider.Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                    .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, getPackageName())
                    .putExtra(android.provider.Settings.EXTRA_CHANNEL_ID, "done"));
        }));

        boolean light = prefs.getBoolean("light", false);
        list.addView(button(light ? "Chuyển sang giao diện tối" : "Chuyển sang giao diện sáng", () -> {
            prefs.edit().putBoolean("light", !light).apply();
            recreate();
        }));
        list.addView(button("Giấy phép", () -> new AlertDialog.Builder(this).setTitle("Thư viện Ksub dùng")
                .setMessage("PaddleOCR PP-OCRv6 (model đọc chữ) — Apache 2.0, PaddlePaddle\n"
                        + "RapidOCR (bản ONNX của model) — Apache 2.0, RapidAI\n"
                        + "ONNX Runtime — MIT, Microsoft\n"
                        + "AndroidX Media3 — Apache 2.0, Google\n"
                        + "jni-rs — MIT / Apache 2.0\n"
                        + "sherpa-onnx — Apache 2.0, k2-fsa\n"
                        + "youtubedl-android — GPL 3.0; yt-dlp — Unlicense; FFmpeg — GPL 3.0\n"
                        + "espeak-ng — GPL 3.0 (mã nguồn Ksub: github.com/0SimpleCatt/ksub-editor)\n"
                        + "Giọng Piper vi_VN: vais1000 — CC BY 4.0 (VAIS-1000); 25hours — InfoRe, chưa rõ giấy phép; "
                        + "vivos — CC BY-NC-SA 4.0 (không dùng cho mục đích thương mại)\n\n"
                        + "Toàn văn: apache.org/licenses/LICENSE-2.0 và opensource.org/license/mit")
                .setPositiveButton("Đóng", null).show()));

        list.addView(label("Phiên bản " + BuildConfig.VERSION_NAME, 16));
        list.addView(button("Kiểm tra cập nhật", () -> Updater.check(this, true)));

        list.addView(label("Nhật ký lỗi", 16));
        String version = "Ksub " + BuildConfig.VERSION_NAME + ", " + Build.MANUFACTURER + " " + Build.MODEL
                + ", Android " + Build.VERSION.RELEASE + "\n";
        list.addView(button("Chép log", () -> {
            ((ClipboardManager) getSystemService(CLIPBOARD_SERVICE))
                    .setPrimaryClip(ClipData.newPlainText("Ksub log", version + AppLog.read(this)));
            toast("Đã chép log");
        }));
        list.addView(button("Chia sẻ log", () -> startActivity(Intent.createChooser(
                new Intent(Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(Intent.EXTRA_TEXT, version + AppLog.read(this)), "Gửi log"))));
        list.addView(button("Xoá log", () -> { AppLog.clear(this); showTab(2); }));
        String text = AppLog.read(this);
        TextView tail = label(text.isEmpty() ? "(chưa có gì)" : text.substring(Math.max(0, text.length() - 3000)), 11);
        tail.setTextIsSelectable(true);
        list.addView(tail);
    }

    private static final class Crash implements Thread.UncaughtExceptionHandler {
        private final Context context;
        private final Thread.UncaughtExceptionHandler next;

        Crash(Context context, Thread.UncaughtExceptionHandler next) {
            this.context = context;
            this.next = next;
        }

        @Override
        public void uncaughtException(Thread thread, Throwable error) {
            AppLog.add(context, "APP VĂNG: " + android.util.Log.getStackTraceString(error));
            if (next != null) next.uncaughtException(thread, error);
        }
    }

    // ---------- Dự án ----------

    private File newProject(String name, Uri uri) {
        File dir = new File(new File(getFilesDir(), "projects"), String.valueOf(System.currentTimeMillis()));
        dir.mkdirs();
        write(new File(dir, "name"), name);
        for (String setting : CARRIED) {  // dự án mới dùng lại chỉnh sửa lần trước
            String value = read(new File(lastSettings(), setting));
            if (!value.isEmpty()) write(new File(dir, setting), value);
        }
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
        style(out, ACCENT, ON_ACCENT);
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
                applyVolume();
                seeking = false;
                p.setOnSeekCompleteListener(done -> {
                    seeking = false;
                    if (wanted >= 0) seek(wanted);
                });
                video.seekTo(1);
            });
            video.setVideoURI(Uri.parse(uri));
            narrator = open(voice());
            music = open(bgm());
            applyVolume();
            stage.addView(video, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
            blurs.clear();
            blurBox = null;
            blurType = 1;
            for (float[] area : Cues.regions(read(new File(dir, "blur")))) {
                blurType = (int) area[5];
                addBlur(stage, -1, area[0] + " " + area[1] + " " + area[2] + " " + area[3]);
            }
            subtitle = new SubtitleView(this, video, read(new File(dir, "style")),
                    () -> write(new File(dir, "style"), subtitle.save()));
            stage.addView(subtitle, new FrameLayout.LayoutParams(-1, -1));
            title = new TitleView(this, video, read(new File(dir, "title")), () -> { saveTitle(); syncTitle(); });
            stage.addView(title, new FrameLayout.LayoutParams(-1, -1));
            box = new RegionBox(this, video, read(new File(dir, "region")), ACCENT);
            box.setVisibility(View.GONE);
            stage.addView(box, new FrameLayout.LayoutParams(-1, -1));
            screen.addView(stage, new LinearLayout.LayoutParams(-1, 0, 3));

            LinearLayout controls = new LinearLayout(this);
            controls.setGravity(Gravity.CENTER_VERTICAL);
            controls.addView(control(R.drawable.ic_split, this::split));
            controls.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 2));
            play = button("▶", () -> { if (video.isPlaying()) video.pause(); else video.start(); });
            style(play, Color.TRANSPARENT, TEXT);
            play.setTextSize(18);
            play.setPadding(dp(14), 0, dp(14), 0);
            controls.addView(play);
            controls.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
            controls.addView(control(R.drawable.ic_undo, () -> step(undo, redo)));
            controls.addView(control(R.drawable.ic_redo, () -> step(redo, undo)));
            controls.addView(control(R.drawable.ic_subtitle, () -> {
                persist();
                boolean open = editor.getVisibility() != View.VISIBLE;
                closePanels();
                editor.setVisibility(open ? View.VISIBLE : View.GONE);
            }));
            screen.addView(controls, new LinearLayout.LayoutParams(-1, dp(36)));
            File voice = new File(dir, "voice.wav");
            timeline = new Timeline(this, voice.exists() ? Uri.fromFile(voice) : null, new Timeline.Listener() {
                @Override public int position() { return video == null ? 0 : video.getCurrentPosition(); }
                @Override public boolean playing() { return video != null && video.isPlaying(); }
                @Override public void seek(int ms) { MainActivity.this.seek(ms); }
                @Override public void select(int to, int index) { MainActivity.this.select(to, index); }
                @Override public void change(int index, long start, long end) { changeCue(index, start, end); }
                @Override public void cover() { saveCover(); }
            });
            timeline.setBackgroundColor(0xFF0F1014);  // màu các lớp vẽ cho nền tối, giữ tối cả khi giao diện sáng
            screen.addView(timeline, new LinearLayout.LayoutParams(-1, dp(214)));
            editor.setVisibility(View.GONE);
        }
        screen.addView(editor, new LinearLayout.LayoutParams(-1, 0, 2));

        ocrPanel = column();
        ocrPanel.setBackground(rounded(CARD));
        ocrPanel.setPadding(dp(12), dp(8), dp(12), dp(8));
        ocrPanel.addView(label("Kéo khung trên video cho vừa đúng MỘT dòng phụ đề.", 14));
        Button start = button("✂ Bắt đầu", this::startOcr);
        style(start, ACCENT, ON_ACCENT);
        ocrPanel.addView(start, spaced(-1, 0));
        ocrPanel.addView(button("Đóng", () -> showOcr(false)), spaced(-1, 0));
        ocrPanel.setVisibility(View.GONE);
        screen.addView(ocrPanel);

        if (video != null) {
            textPanel = panel("Sửa chữ. Kéo chữ trên video để đổi vị trí.");
            LinearLayout line = new LinearLayout(this);
            cueText = new EditText(this);
            line.addView(cueText, new LinearLayout.LayoutParams(0, -2, 1));
            line.addView(button("✓", this::applyText));
            textPanel.addView(line);
            textPanel.addView(label("Cỡ chữ", 13));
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
            screen.addView(textPanel);

            titlePanel = panel("Sửa tiêu đề");
            LinearLayout titleLine = new LinearLayout(this);
            titleText = new EditText(this);
            titleText.setSingleLine(true);
            titleLine.addView(titleText, new LinearLayout.LayoutParams(0, -2, 1));
            titleLine.addView(button("✓", () -> {
                String value = titleText.getText().toString().replaceAll("\\s+", " ").trim();
                if (value.isEmpty()) return;
                title.text = value;
                saveTitle();
            }));
            titlePanel.addView(titleLine);
            LinearLayout fonts = new LinearLayout(this);
            for (int i = 0; i < TitleView.FONTS.length; i++) {
                int index = i;
                Button b = button(TitleView.FONT_NAMES[i], () -> { title.font = index; saveTitle(); });
                b.setTypeface(Typeface.create(TitleView.FONTS[i], Typeface.NORMAL));
                fonts.addView(b, spaced(-2, 0));
            }
            HorizontalScrollView fontRow = new HorizontalScrollView(this);
            fontRow.addView(fonts);
            titlePanel.addView(fontRow);
            titleSize = slider(100, 0, value -> { title.size = .025f + value * .00175f; saveTitle(); });
            titleFade = slider(90, 0, value -> { title.fade = value; saveTitle(); });
            titleSpeed = slider(300, 100, value -> { title.speed = Math.max(10, value); saveTitle(); });
            titlePanel.addView(label("Cỡ chữ", 13));
            titlePanel.addView(numbered(titleSize));
            titlePanel.addView(label("Độ mờ", 13));
            titlePanel.addView(numbered(titleFade));
            titlePanel.addView(label("Tốc độ chuyển động (%)", 13));
            titlePanel.addView(numbered(titleSpeed));
            titlePanel.addView(button("Xong", this::closePanels), spaced(-1, 0));
            screen.addView(titlePanel);

            blurPanel = panel("Chạm một vùng để chọn, kéo để di chuyển, kéo góc để đổi cỡ.");
            List<float[]> saved = Cues.regions(read(new File(dir, "blur")));
            LinearLayout blurTools = new LinearLayout(this);
            blurTools.addView(button("Thêm vùng mờ", () -> {
                float[] at = blurBox == null ? new float[] {.1f, .78f, .9f, .98f} : blurBox.region();
                float up = Math.min(at[1], at[3] - at[1] + .03f);  // vùng mới nằm ngay trên vùng đang chọn
                addBlur((ViewGroup) video.getParent(), ((ViewGroup) video.getParent()).indexOfChild(subtitle),
                        blurBox == null ? "" : at[0] + " " + (at[1] - up) + " " + at[2] + " " + (at[3] - up));
                openBlur();
            }), new LinearLayout.LayoutParams(0, -2, 1));
            blurTools.addView(button("Loại mờ", this::askBlurType), new LinearLayout.LayoutParams(0, -2, 1));
            blurTools.addView(button("Xoá vùng", this::deleteBlur), new LinearLayout.LayoutParams(0, -2, 1));
            blurPanel.addView(blurTools);
            blurBar = slider(60, saved.isEmpty() ? 36 : Math.min(60, Math.round(saved.get(0)[4] * 60)),
                    value -> { saveBlur(); previewBlur(); });
            LinearLayout strength = column();
            strength.addView(label("Độ mờ (áp cho tất cả vùng)", 13));
            strength.addView(numbered(blurBar));
            blurStrength = strength;
            blurPanel.addView(strength);
            blurPanel.addView(button("Xong", this::closePanels), spaced(-1, 0));
            screen.addView(blurPanel);
        }

        status = label("", 13);
        status.addTextChangedListener(new TextWatcher() {  // trống thì không chiếm chỗ
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable s) { status.setVisibility(s.length() == 0 ? View.GONE : View.VISIBLE); }
        });
        status.setVisibility(View.GONE);
        screen.addView(status);
        bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setVisibility(View.GONE);
        screen.addView(bar);

        LinearLayout tools = new LinearLayout(this);
        menuRow = new LinearLayout(this);
        tools.addView(menuRow);
        stopButton = button("Dừng", this::cancelJob);
        style(stopButton, Color.TRANSPARENT, ACCENT);
        stopButton.setCompoundDrawablesWithIntrinsicBounds(0, R.drawable.ic_stop, 0, 0);
        stopButton.setCompoundDrawableTintList(ColorStateList.valueOf(ACCENT));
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
        showMenu("main");
        if (video != null) ui.post(tick);
    }

    // ---------- Thanh công cụ ----------

    private void showMenu(String name) {
        menu = name;
        if (title != null) {
            title.selected = name.equals("title");
            title.invalidate();
        }
        menuRow.removeAllViews();
        boolean film = video != null;
        Runnable all = () -> translate(-1);
        if (!name.equals("main")) {
            Button b = button("‹", () -> select(Timeline.NONE, 0));
            b.setTextSize(26);
            menuRow.addView(b, new LinearLayout.LayoutParams(dp(36), dp(70)));
        }
        switch (name) {
            case "main":
                item("Tạo Phụ Đề", R.drawable.ic_scan, film ? () -> showOcr(true) : null, 1);
                item("Phụ Đề", R.drawable.ic_subtitle, () -> { closePanels(); showMenu("sub"); }, 1);
                item("Âm Thanh", R.drawable.ic_music, () -> { closePanels(); showMenu("sound"); }, 1);
                item("Tiêu đề", R.drawable.ic_title, film ? this::openTitle : null, 1);
                item("Làm mờ", R.drawable.ic_blur, film ? this::openBlur : null, 2);
                break;
            case "sub":
                item("Thêm Phụ Đề", R.drawable.ic_text, film ? this::addCue : null, 1);
                item("Thêm Chú Thích", R.drawable.ic_note, null, 2);
                item("Trích Xuất Văn Bản", R.drawable.ic_extract, this::export, 1);
                item("Dịch", R.drawable.ic_translate, all, 1);
                item("Thay Thế", R.drawable.ic_replace, this::replaceAll, 1);
                item("Thêm SRT", R.drawable.ic_import, () -> startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), OPEN_SRT), 1);
                break;
            case "sound":
                item("Chuyển Văn Bản Thành Giọng Nói", R.drawable.ic_voice, this::askVoice, 1);
                item("Thêm Audio Nền", R.drawable.ic_music, this::askMusic, 1);
                break;
            case "text":
                item("Chọn Nhiều", R.drawable.ic_multi, null, 2);
                item("Sửa", R.drawable.ic_edit, this::openText, 1);
                item("Tách", R.drawable.ic_split, this::split, 1);
                item("Trích Xuất Văn Bản", R.drawable.ic_extract, this::export, 1);
                item("Xóa", R.drawable.ic_delete, this::deleteCue, 1);
                item("Dịch", R.drawable.ic_translate, () -> translate(selected), 1);
                item("Chuyển Văn Bản Thành Giọng Nói", R.drawable.ic_voice, this::askVoice, 1);
                item("Thay Thế", R.drawable.ic_replace, this::replaceAll, 1);
                break;
            case "title":
                item("Sửa", R.drawable.ic_edit, this::editTitle, 1);
                item("Xóa", R.drawable.ic_delete, () -> {
                    closePanels();
                    title.text = "";
                    new File(project, "title").delete();
                    new File(lastSettings(), "title").delete();
                    select(Timeline.NONE, 0);
                }, 1);
                item("Chuyển động", R.drawable.ic_motion, () -> {
                    title.bounce = !title.bounce;
                    saveTitle();
                    if (title.bounce) video.start();
                    toast(title.bounce ? "Tiêu đề đang nảy. Bấm lần nữa để dừng" : "Đã tắt chuyển động");
                }, 1);
                item("Mặc định", R.drawable.ic_pin, () -> { title.reset(); saveTitle(); syncTitle(); }, 1);
                break;
            case "video":
                item("Âm lượng", R.drawable.ic_volume, this::openVolume, 1);
                item("Tốc độ", R.drawable.ic_speed, null, 3);
                item("Thêm âm thanh video", R.drawable.ic_music, this::askMusic, 1);
                item("Tách âm thanh", R.drawable.ic_voice, this::extractAudio, 1);
                item("Tạo ảnh bìa", R.drawable.ic_image, this::saveCover, 1);
                break;
            default:  // audio
                item("Chọn Nhiều", R.drawable.ic_multi, null, 3);
                item("Âm Lượng", R.drawable.ic_volume, () -> openLevel("Âm lượng thuyết minh", "voicevol", 100), 1);
                item("Xóa", R.drawable.ic_delete, () -> { voice().delete(); select(Timeline.NONE, 0); reopen(); }, 1);
        }
    }

    /** action null = chưa làm: để mờ và báo sẽ có ở đợt nào. */
    private void item(String text, int icon, Runnable action, int stage) {
        Button b = button(text, () -> {
            if (busy) return;
            if (action != null) action.run();
            else toast(video == null && stage == 1 ? "Cần dự án có video" : "Chưa làm xong, sẽ có ở đợt " + stage);
        });
        style(b, Color.TRANSPARENT, TEXT);
        b.setTextSize(11);
        b.setMinWidth(dp(72));
        b.setMaxWidth(dp(112));
        b.setGravity(Gravity.CENTER_HORIZONTAL);
        b.setPadding(dp(2), dp(8), dp(2), 0);
        b.setCompoundDrawablesWithIntrinsicBounds(0, icon, 0, 0);
        b.setCompoundDrawableTintList(ColorStateList.valueOf(TEXT));
        b.setCompoundDrawablePadding(dp(4));
        if (action == null) b.setAlpha(.4f);
        menuRow.addView(b, new LinearLayout.LayoutParams(-2, dp(70)));
    }

    private Button control(int icon, Runnable action) {
        Button b = button("", () -> { if (!busy) action.run(); });
        style(b, Color.TRANSPARENT, TEXT);
        b.setCompoundDrawablesWithIntrinsicBounds(icon, 0, 0, 0);
        b.setCompoundDrawableTintList(ColorStateList.valueOf(TEXT));
        b.setPadding(dp(11), 0, dp(11), 0);
        return b;
    }

    private void select(int to, int index) {
        if (busy) return;
        track = to;
        selected = index;
        closePanels();
        if (editor != null && video != null) editor.setVisibility(View.GONE);
        showMenu(to == Timeline.TEXT ? "text" : to == Timeline.VIDEO ? "video" : to == Timeline.AUDIO ? "audio" : "main");
    }

    private boolean textSelected() {
        return track == Timeline.TEXT && selected < times.size();
    }

    // ---------- Tiêu đề ----------

    private void openTitle() {
        closePanels();
        editor.setVisibility(View.GONE);
        track = Timeline.NONE;
        if (title.text.isEmpty()) {
            title.reset();
            title.text = "Tiêu đề";
            saveTitle();
        }
        showMenu("title");
    }

    private void saveTitle() {
        if (project != null && !title.text.isEmpty()) write(new File(project, "title"), title.save());
        title.invalidate();
    }

    private void editTitle() {
        closePanels();
        video.pause();
        titleText.setText(title.text);
        syncTitle();
        titlePanel.setVisibility(View.VISIBLE);
    }

    private void syncTitle() {
        titleSize.setProgress(Math.round((title.size - .025f) / .00175f));
        titleFade.setProgress(title.fade);
        titleSpeed.setProgress(title.speed);
    }

    // ---------- Sửa câu ----------

    private void addCue() {
        closePanels();
        video.pause();
        persist();
        // SRT đang lỗi thì không ghi đè lên chữ người dùng đã gõ
        if (!editor.getText().toString().trim().isEmpty() && checked() == null) return;
        int i = Cues.add(times, texts, video.getCurrentPosition(), video.getDuration(), "Chữ mới");
        if (i < 0) { toast("Chỗ này đã có câu. Tua tới chỗ trống"); return; }
        writeCues();
        select(Timeline.TEXT, i);
        openText();
    }

    private void split() {
        persist();
        long at = video.getCurrentPosition();
        int i = textSelected() ? selected : -1;
        for (int j = 0; i < 0 && j < times.size(); j++)
            if (at >= times.get(j)[0] && at < times.get(j)[1]) i = j;
        if (i < 0 || !Cues.split(times, texts, i, at)) { toast("Đưa vạch trắng vào giữa câu muốn tách"); return; }
        writeCues();
    }

    private void deleteCue() {
        if (!textSelected()) return;
        times.remove(selected);
        texts.remove(selected);
        writeCues();
        select(Timeline.NONE, 0);
    }

    private void changeCue(int index, long start, long end) {
        if (busy || index >= times.size()) return;
        times.set(index, new long[] {start, end});
        writeCues();
    }

    private void openText() {
        if (!textSelected()) return;
        closePanels();
        video.pause();
        seek((int) times.get(selected)[0]);
        cueText.setText(texts.get(selected));
        subtitle.editing = true;
        subtitle.invalidate();
        textPanel.setVisibility(View.VISIBLE);
    }

    private void applyText() {
        String value = cueText.getText().toString().replaceAll("\\s+", " ").trim();
        if (textSelected() && !value.isEmpty()) {
            texts.set(selected, value);
            writeCues();
        }
        closePanels();
    }

    private void replaceAll() {
        persist();
        LinearLayout form = column();
        EditText find = new EditText(this), with = new EditText(this);
        find.setHint("Tìm");
        with.setHint("Thay bằng");
        form.addView(find);
        form.addView(with);
        new AlertDialog.Builder(this).setTitle("Thay thế trong tất cả các câu").setView(form)
                .setPositiveButton("Thay", (d, w) -> {
                    String from = find.getText().toString();
                    if (from.isEmpty()) return;
                    int count = 0;
                    for (int i = 0; i < texts.size(); i++) {
                        String changed = texts.get(i).replace(from, with.getText().toString()).trim();
                        if (changed.equals(texts.get(i)) || changed.isEmpty()) continue;
                        texts.set(i, changed);
                        count++;
                    }
                    if (count > 0) writeCues();
                    toast("Đã thay trong " + count + " câu");
                })
                .setNegativeButton("Huỷ", null).show();
    }

    /** Ghi phụ đề mới, nhớ bản cũ để hoàn tác. */
    private void setSrt(String srt) {
        String old = editor.getText().toString();
        if (!old.equals(srt)) {
            undo.push(old);
            redo.clear();
            if (undo.size() > 50) undo.removeLast();
        }
        editor.setText(srt);
        persist();
    }

    private void step(ArrayDeque<String> from, ArrayDeque<String> to) {
        if (from.isEmpty()) return;
        to.push(editor.getText().toString());
        editor.setText(from.pop());
        persist();
        select(Timeline.NONE, 0);
    }

    // ---------- Âm lượng, ảnh bìa ----------

    private File voice() {
        return new File(project, "voice.wav");
    }

    private File bgm() {
        return new File(project, "bgm");
    }

    private static MediaPlayer open(File file) {
        if (!file.exists()) return null;
        MediaPlayer p = new MediaPlayer();
        try {
            p.setDataSource(file.getPath());
            p.prepare();
            return p;
        } catch (IOException | IllegalStateException e) {
            p.release();
            return null;
        }
    }

    /** Giữ tiếng phụ khớp với video; loop = nhạc nền lặp lại cho đủ dài. */
    private void follow(MediaPlayer p, int at, boolean loop) {
        if (p == null) return;
        int length = p.getDuration();
        if (!video.isPlaying() || length <= 0 || (!loop && at >= length)) {
            if (p.isPlaying()) p.pause();
            return;
        }
        int target = loop ? at % length : at;
        if (!p.isPlaying() || Math.abs(p.getCurrentPosition() - target) > 300) {
            p.seekTo(target, MediaPlayer.SEEK_CLOSEST);
            p.start();
        }
    }

    private float level(String name, int fallback) {
        String saved = project == null ? "" : read(new File(project, name));
        return saved.isEmpty() ? fallback / 100f : Integer.parseInt(saved.trim()) / 100f;
    }

    private void openLevel(String title, String name, int fallback) {
        File dir = project;
        SeekBar s = slider(100, Math.round(level(name, fallback) * 100), value -> {
            write(new File(dir, name), String.valueOf(value));
            applyVolume();
        });
        new AlertDialog.Builder(this).setTitle(title).setView(numbered(s)).setPositiveButton("Xong", null).show();
    }

    private void askMusic() {
        if (video == null) { toast("Cần dự án có video"); return; }
        Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("audio/*");
        if (!bgm().exists()) { startActivityForResult(pick, PICK_MUSIC); return; }
        new AlertDialog.Builder(this).setTitle("Nhạc nền")
                .setItems(new String[] {"Âm lượng", "Chọn bài khác", "Xoá nhạc nền"}, (d, which) -> {
                    if (which == 0) openLevel("Âm lượng nhạc nền", "bgmvol", 30);
                    else if (which == 1) startActivityForResult(pick, PICK_MUSIC);
                    else { bgm().delete(); reopen(); }
                }).show();
    }

    /** Lưu tiếng gốc của video thành file m4a trong Music/Ksub. */
    private void extractAudio() {
        if (video == null) return;
        Uri source = Uri.parse(read(new File(project, "video")));
        File out = new File(getCacheDir(), "tach-tieng-" + System.currentTimeMillis() + ".m4a");
        toast("Đang tách âm thanh…");
        androidx.media3.transformer.Transformer.Listener done = new androidx.media3.transformer.Transformer.Listener() {
            @Override
            public void onCompleted(androidx.media3.transformer.Composition c, androidx.media3.transformer.ExportResult r) {
                new Thread(() -> {
                    String message = "Đã lưu vào Music/Ksub";
                    try {
                        Downloader.save(MainActivity.this, out, "audio/mp4");
                    } catch (IOException e) {
                        message = "Lỗi tách âm thanh: " + e.getMessage();
                    }
                    out.delete();
                    String shown = message;
                    ui.post(() -> toast(shown));
                }).start();
            }

            @Override
            public void onError(androidx.media3.transformer.Composition c, androidx.media3.transformer.ExportResult r,
                    androidx.media3.transformer.ExportException error) {
                out.delete();
                toast("Lỗi tách âm thanh (video có tiếng không?)");
            }
        };
        new androidx.media3.transformer.Transformer.Builder(this).addListener(done).build().start(
                new androidx.media3.transformer.EditedMediaItem.Builder(androidx.media3.common.MediaItem.fromUri(source))
                        .setRemoveVideo(true).build(), out.getPath());
    }

    private void askVoice() {
        if (video == null) { toast("Cần dự án có video"); return; }
        if (!voice().exists()) { pickVoice(); return; }
        new AlertDialog.Builder(this).setMessage("Dự án đã có thuyết minh.")
                .setPositiveButton("Tạo lại", (d, w) -> pickVoice())
                .setNeutralButton("Xoá", (d, w) -> { voice().delete(); reopen(); })
                .setNegativeButton("Huỷ", null).show();
    }

    private void reopen() {
        File dir = project;
        persist();
        closeEditor();
        openProject(dir);
    }

    /** Chọn giọng (nhớ cho mọi dự án), nghe thử rồi mới tạo thuyết minh. */
    private void pickVoice() {
        if (busy) return;
        SharedPreferences prefs = getSharedPreferences("settings", MODE_PRIVATE);
        LinearLayout box = column();
        box.setPadding(dp(20), dp(8), dp(20), 0);
        RadioGroup group = new RadioGroup(this);
        for (int i = 0; i < Voice.NAMES.length; i++) {
            RadioButton choice = new RadioButton(this);
            choice.setId(i + 1);
            choice.setText(Voice.NAMES[i]);
            group.addView(choice);
        }
        NumberPicker speaker = new NumberPicker(this);
        speaker.setMinValue(1);
        speaker.setMaxValue(Voice.SPEAKERS);
        speaker.setValue(prefs.getInt("speaker", 1));
        // SeekBar bắt đầu từ 0 nên cộng mức thấp nhất: tốc độ 70–150%, độ cao 80–140%
        SeekBar tempo = slider(80, Math.round(voiceTempo() * 100) - 70, v -> { });
        SeekBar pitch = slider(60, Math.round(voicePitch() * 100) - 80, v -> { });
        group.setOnCheckedChangeListener((g, id) -> speaker.setVisibility(id - 1 == Voice.VIVOS ? View.VISIBLE : View.GONE));
        speaker.setVisibility(View.GONE);
        group.check(prefs.getInt("voice", 0) + 1);
        box.addView(group);
        box.addView(speaker, new LinearLayout.LayoutParams(-2, dp(120)));
        box.addView(label("Tốc độ đọc", 13));
        box.addView(percentBar(tempo, 70));
        box.addView(label("Độ cao giọng (100% = gốc, 125% = giọng bé)", 13));
        box.addView(percentBar(pitch, 80));
        Runnable keep = () -> prefs.edit().putInt("voice", group.getCheckedRadioButtonId() - 1)
                .putInt("speaker", speaker.getValue()).putInt("tempo", tempo.getProgress() + 70).putInt("pitch", pitch.getProgress() + 80).apply();
        ScrollView scroll = new ScrollView(this);
        scroll.addView(box);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Giọng đọc").setView(scroll)
                .setPositiveButton("Tạo thuyết minh", (d, w) -> { keep.run(); makeVoice(); })
                .setNeutralButton("Nghe thử", null)
                .setNegativeButton("Huỷ", null).show();
        // gắn sau khi show để bấm Nghe thử không đóng hộp thoại
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> { keep.run(); tryVoice(); });
    }

    /** Thanh kéo có số phần trăm thật phía trước; base là mức ứng với vị trí 0. */
    private LinearLayout percentBar(SeekBar s, int base) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView number = label(s.getProgress() + base + "%", 16);
        row.addView(number, new LinearLayout.LayoutParams(dp(52), -2));
        row.addView(s, new LinearLayout.LayoutParams(0, -2, 1));
        s.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int v, boolean fromUser) { number.setText(v + base + "%"); }
            @Override public void onStartTrackingTouch(SeekBar bar) { }
            @Override public void onStopTrackingTouch(SeekBar bar) { }
        });
        return row;
    }

    private int voiceSpeaker(int voice) {
        return voice == Voice.VIVOS ? getSharedPreferences("settings", MODE_PRIVATE).getInt("speaker", 1) - 1 : 0;
    }

    private float voicePitch() {
        SharedPreferences prefs = getSharedPreferences("settings", MODE_PRIVATE);
        return prefs.getInt("pitch", prefs.getBoolean("child", true) ? 125 : 100) / 100f;  // "child": lựa chọn bản cũ
    }

    private float voiceTempo() {
        return getSharedPreferences("settings", MODE_PRIVATE).getInt("tempo", 100) / 100f;
    }

    private void tryVoice() {
        if (busy) return;
        int voice = getSharedPreferences("settings", MODE_PRIVATE).getInt("voice", 0);
        int speaker = voiceSpeaker(voice);
        float pitch = voicePitch(), tempo = voiceTempo();
        File sample = new File(getCacheDir(), "sample.wav");
        video.pause();
        begin("Đang chuẩn bị giọng đọc…");
        new Thread(() -> {
            try {
                File home = Voice.install(this, voice, done -> ui.post(() -> progress("Đang tải giọng", done)), () -> stop);
                Voice.speak(home, speaker, pitch, tempo, Collections.singletonList(new long[] {0, 5000}),
                        Collections.singletonList("Xin chào, đây là giọng thuyết minh thử của Ksub Editor."),
                        5000, sample, done -> { }, () -> stop);
                ui.post(() -> {
                    endJob("Đang phát giọng thử");
                    MediaPlayer player = MediaPlayer.create(this, Uri.fromFile(sample));
                    if (player == null) return;
                    player.setOnCompletionListener(MediaPlayer::release);
                    player.start();
                });
            } catch (Throwable e) {
                ui.post(() -> endJob("Lỗi: " + e.getMessage()));
            }
        }).start();
    }

    private void makeVoice() {
        if (busy || checked() == null) return;
        refreshCues();
        if (texts.isEmpty()) { toast("Chưa có phụ đề để đọc"); return; }
        for (String text : texts)
            if (text.codePoints().anyMatch(c -> c >= 0x4E00 && c <= 0x9FFF)) { toast("Còn câu tiếng Trung, bấm Dịch trước"); return; }
        int length = video.getDuration();
        if (length <= 0) { toast("Đợi video tải xong đã"); return; }
        persist();
        video.pause();
        if (narrator != null) narrator.release();
        narrator = null;
        if (music != null) music.release();
        music = null;
        File dir = project, target = voice();
        List<long[]> at = new ArrayList<>(times);
        List<String> lines = new ArrayList<>(texts);
        int voice = getSharedPreferences("settings", MODE_PRIVATE).getInt("voice", 0);
        int speaker = voiceSpeaker(voice);
        float pitch = voicePitch(), tempo = voiceTempo();
        begin("Đang chuẩn bị giọng đọc…");
        new Thread(() -> {
            try {
                File home = Voice.install(this, voice, done -> ui.post(() -> progress("Đang tải giọng", done)), () -> stop);
                Voice.speak(home, speaker, pitch, tempo, at, lines, length, target, done -> ui.post(() -> progress("Đang đọc", done)), () -> stop);
                ui.post(() -> {
                    endJob("Thuyết minh xong");
                    if (editor != null && dir.equals(project)) reopen();
                });
            } catch (Throwable e) {
                ui.post(() -> endJob("Lỗi: " + e.getMessage()));
            }
        }).start();
    }

    private float volume() {
        String saved = project == null ? "" : read(new File(project, "volume"));
        return saved.isEmpty() ? 1 : Integer.parseInt(saved.trim()) / 100f;
    }

    private void applyVolume() {
        if (player != null) player.setVolume(volume(), volume());
        float voiceLevel = level("voicevol", 100), musicLevel = level("bgmvol", 30);
        if (narrator != null) narrator.setVolume(voiceLevel, voiceLevel);
        if (music != null) music.setVolume(musicLevel, musicLevel);
    }

    private void openVolume() {
        File dir = project;
        SeekBar s = slider(100, Math.round(volume() * 100), value -> {
            write(new File(dir, "volume"), String.valueOf(value));
            applyVolume();
        });
        new AlertDialog.Builder(this).setTitle("Âm lượng video").setView(numbered(s))
                .setPositiveButton("Xong", null).show();
    }

    private void saveCover() {
        if (busy || video == null) return;
        video.pause();
        pending = String.valueOf(video.getCurrentPosition());
        startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("image/jpeg").putExtra(Intent.EXTRA_TITLE, "ksub-anh-bia.jpg"), SAVE_COVER);
    }

    private void writeCover(Uri target) {
        if (project == null) { discard(target); return; }
        Uri source = Uri.parse(read(new File(project, "video")));
        long at = Long.parseLong(pending);
        new Thread(() -> {
            String message = "Đã lưu ảnh bìa";
            MediaMetadataRetriever frames = new MediaMetadataRetriever();
            try (OutputStream out = getContentResolver().openOutputStream(target, "wt")) {
                frames.setDataSource(this, source);
                frames.getFrameAtTime(at * 1000, MediaMetadataRetriever.OPTION_CLOSEST)
                        .compress(Bitmap.CompressFormat.JPEG, 92, out);
            } catch (Exception e) {
                discard(target);
                message = "Lỗi lưu ảnh bìa: " + e.getMessage();
            } finally {
                try { frames.release(); } catch (Exception ignored) { }
            }
            String shown = message;
            ui.post(() -> toast(shown));
        }).start();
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
        titlePanel.setVisibility(View.GONE);
        blurPanel.setVisibility(View.GONE);
        box.setVisibility(View.GONE);
        ocrPanel.setVisibility(View.GONE);
        subtitle.editing = false;
        subtitle.invalidate();
        for (RegionBox b : blurs) {
            b.handles = false;
            b.preview(null);
        }
    }

    private void addBlur(ViewGroup stage, int index, String area) {
        RegionBox b = new RegionBox(this, video, area, Color.WHITE);
        b.handles = false;
        b.look = blurType;
        b.touched = () -> blurBox = b;
        b.changed = () -> { saveBlur(); previewBlur(); };
        stage.addView(b, index, new FrameLayout.LayoutParams(-1, -1));
        blurs.add(b);
        blurBox = b;
    }

    private void openBlur() {
        closePanels();
        video.pause();
        editor.setVisibility(View.GONE);
        if (blurs.isEmpty()) addBlur((ViewGroup) video.getParent(), ((ViewGroup) video.getParent()).indexOfChild(subtitle), "");
        for (RegionBox b : blurs) {
            b.handles = true;
            b.look = blurType;
            b.invalidate();
        }
        blurStrength.setVisibility(blurType == 2 ? View.GONE : View.VISIBLE);
        blurPanel.setVisibility(View.VISIBLE);
        saveBlur();
        previewBlur();
    }

    private void askBlurType() {
        String[] names = {"Kính lỏng (liquid glass)", "Mờ mượt – Có điều chỉnh độ mờ", "Tái tạo – Không có điều chỉnh độ mờ"};
        new AlertDialog.Builder(this).setTitle("Loại mờ")
                .setSingleChoiceItems(names, blurType, (d, which) -> {
                    blurType = which;
                    d.dismiss();
                    openBlur();
                }).show();
    }

    private void deleteBlur() {
        if (blurBox == null) return;
        ((ViewGroup) blurBox.getParent()).removeView(blurBox);
        blurs.remove(blurBox);
        blurBox = blurs.isEmpty() ? null : blurs.get(blurs.size() - 1);
        if (blurBox != null) {
            saveBlur();
            previewBlur();
            return;
        }
        new File(project, "blur").delete();
        new File(lastSettings(), "blur").delete();
        closePanels();
    }

    /** Mỗi vùng: trái, trên, phải, dưới, độ mờ (0..1), loại. */
    private List<float[]> blurAreas() {
        List<float[]> all = new ArrayList<>();
        for (RegionBox b : blurs) {
            float[] r = b.region();
            all.add(new float[] {r[0], r[1], r[2], r[3], blurBar.getProgress() / 60f, blurType});
        }
        return all;
    }

    private void saveBlur() {
        if (blurs.isEmpty() || project == null) return;
        StringBuilder out = new StringBuilder();
        for (float[] a : blurAreas())
            out.append(a[0] + " " + a[1] + " " + a[2] + " " + a[3] + " " + a[4] + " " + (int) a[5] + "\n");
        write(new File(project, "blur"), out.toString());
    }

    /** Xem trước độ mờ trên khung hình đang dừng (gần đúng so với video xuất ra). */
    private void previewBlur() {
        if (project == null || blurs.isEmpty()) return;
        List<RegionBox> targets = new ArrayList<>(blurs);
        List<float[]> areas = blurAreas();
        Uri uri = Uri.parse(read(new File(project, "video")));
        long at = video.getCurrentPosition();
        int request = ++blurRequest;
        new Thread(() -> {
            MediaMetadataRetriever source = new MediaMetadataRetriever();
            try {
                source.setDataSource(this, uri);
                Bitmap frame = source.getFrameAtTime(at * 1000, MediaMetadataRetriever.OPTION_CLOSEST);
                if (frame == null) return;
                for (int i = 0; i < areas.size(); i++) {
                    float[] area = areas.get(i);
                    Bitmap part = crop(frame, area);
                    int w = part.getWidth(), h = part.getHeight(), smallW, smallH;
                    if (area[5] == 2) {  // tái tạo: chỉ giữ mép trên và dưới, phóng ra thành dải chuyển màu
                        Bitmap edges = Bitmap.createBitmap(w, 2, Bitmap.Config.ARGB_8888);
                        Canvas canvas = new Canvas(edges);
                        canvas.drawBitmap(part, new Rect(0, 0, w, 1), new Rect(0, 0, w, 1), null);
                        canvas.drawBitmap(part, new Rect(0, h - 1, w, h), new Rect(0, 1, w, 2), null);
                        part = edges;
                        smallW = Math.max(1, w / 16);
                        smallH = 2;
                    } else {  // thu nhỏ rồi phóng to lại cho ra hiệu ứng mờ
                        float frameHeight = h / Math.max(.01f, area[3] - area[1]);
                        float shrink = Math.max(1, BlurEffect.radius(area[4]) * frameHeight);
                        smallW = Math.max(1, (int) (w / shrink));
                        smallH = Math.max(1, (int) (h / shrink));
                    }
                    Bitmap small = Bitmap.createScaledBitmap(part, smallW, smallH, true);
                    RegionBox target = targets.get(i);
                    ui.post(() -> {
                        if (request == blurRequest && target.handles) target.preview(small);
                    });
                }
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

    /** Ghi lại SRT từ danh sách câu sau khi sửa trên timeline. */
    private void writeCues() {
        if (editor == null) return;
        StringBuilder srt = new StringBuilder();
        for (int i = 0; i < times.size(); i++)
            srt.append(i + 1).append('\n').append(stamp(times.get(i)[0])).append(" --> ")
                    .append(stamp(times.get(i)[1])).append('\n').append(texts.get(i)).append("\n\n");
        setSrt(srt.toString());
    }

    private static String stamp(long ms) {
        return String.format(Locale.ROOT, "%02d:%02d:%02d,%03d", ms / 3600000, ms / 60000 % 60, ms / 1000 % 60, ms % 1000);
    }

    private void startOcr() {
        if (busy) return;
        if (editor.getText().toString().trim().isEmpty()) { runOcr(); return; }
        new AlertDialog.Builder(this).setMessage("Phụ đề hiện tại sẽ được thay bằng kết quả quét. Tiếp tục?")
                .setPositiveButton("Quét", (d, w) -> runOcr()).setNegativeButton("Huỷ", null).show();
    }

    private void runOcr() {
        File dir = project;
        String uri = read(new File(dir, "video"));
        float[] area = box.region();
        String box4 = area[0] + " " + area[1] + " " + area[2] + " " + area[3];
        write(new File(dir, "region"), box4);
        String region = box4 + " onnx8 v5";  // đổi model thì đổi số để quét lại từ đầu
        // ocr.tsv giữ các khung đã đọc để lần sau chạy tiếp
        File cache = new File(dir, "ocr.tsv");
        String old = read(cache);
        StringBuilder done = new StringBuilder(old.startsWith(region + "\n") ? old : region + "\n");
        closePanels();
        begin("Đang quét…");
        new Thread(() -> {
            MediaMetadataRetriever source = new MediaMetadataRetriever();
            OnnxOcr local = null;
            try {
                local = new OnnxOcr(this);
                source.setDataSource(this, Uri.parse(uri));
                long duration = Long.parseLong(source.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION));
                Set<Long> have = new HashSet<>();
                String[] lines = done.toString().split("\n");
                for (int i = 1; i < lines.length; i++) have.add(Long.parseLong(lines[i].split("\t", 2)[0]));
                OnnxOcr engine = local;
                log("QUÉT onnx vùng=" + box4 + " dài=" + duration
                        + "ms đã có=" + have.size() + " khung");
                String[] last = {""};
                int step = 100;
                boolean[][] mask = {null};
                long[] read = {0};  // mốc của lần đọc chữ gần nhất
                FrameReader.read(this, Uri.parse(uri), area, step, new FrameReader.Sink() {
                    @Override public boolean running() { return !stop; }
                    @Override public boolean want(long ms) { return !have.contains(ms); }
                    @Override public void info(String line) { log(line); }
                    @Override public void frame(long ms, long actual, Bitmap part) throws Exception {
                        ui.post(() -> progress("Đang quét", (int) Math.min(100, 100 * ms / duration)));
                        // chữ chưa đổi thì dùng lại kết quả, khỏi đọc lại
                        int[] pixels = new int[part.getWidth() * part.getHeight()];
                        part.getPixels(pixels, 0, part.getWidth(), 0, 0, part.getWidth(), part.getHeight());
                        boolean[] now = Cues.textMask(pixels, part.getWidth(), part.getHeight());
                        int same = Cues.compare(mask[0], now);
                        boolean unchanged = (same == 1 && ms - read[0] < 1000) || (same == 0 && ms - read[0] < 300);
                        if (!unchanged) {
                            mask[0] = now;
                            read[0] = ms;
                            engine.read(part);
                        }
                        done.append(ms).append('\t').append(engine.text()).append('\n');
                        if (unchanged) return;
                        write(cache, done.toString());
                        // Onnx: chỉ ghi khi chữ đổi cho log đỡ dài
                        if (!engine.raw.equals(last[0])) {
                            last[0] = engine.raw;
                            if (engine.score >= 0.6f) {
                                String found = stamp(ms).substring(3, 8) + " " + engine.raw;
                                ui.post(() -> note(found));
                            }
                            log("khung " + ms + " (thật " + actual + ") tin cậy " + Math.round(engine.score * 100)
                                    + (engine.score < 0.6f ? " BỎ: " : ": ") + engine.raw
                                    + (engine.cut.isEmpty() ? "" : " [bỏ mép " + engine.cut + "]"));
                        }
                    }
                });
                write(cache, done.toString());
                if (stop) throw new IOException("Đã dừng. Bấm Bắt đầu để quét tiếp");
                String srt = framesToSrt(done.toString(), step);
                log("SRT sau quét:\n" + srt);
                if (srt.isEmpty()) throw new IOException("Không thấy phụ đề trong khung đã chọn");
                ui.post(() -> {
                    File current = new File(dir, "sub.srt");
                    if (current.exists()) write(new File(dir, "truoc-ocr.srt"), read(current));
                    new File(dir, "goc.srt").delete();
                    if (!dir.equals(project)) write(current, srt);
                    endJob("Quét xong. Vào Phụ Đề rồi bấm Dịch");
                    if (editor != null && dir.equals(project)) setSrt(srt);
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
        return frame == null ? null : crop(frame, area);
    }

    private static Bitmap crop(Bitmap frame, float[] area) {
        int x = (int) (area[0] * frame.getWidth()), y = (int) (area[1] * frame.getHeight());
        int w = Math.max(1, Math.min(frame.getWidth() - x, (int) ((area[2] - area[0]) * frame.getWidth())));
        int h = Math.max(1, Math.min(frame.getHeight() - y, (int) ((area[3] - area[1]) * frame.getHeight())));
        return Bitmap.createBitmap(frame, x, y, w, h);
    }


    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void cancelJob() {
        if (!busy) return;
        stop = true;
        if (status != null) status.setText("Đang dừng…");
        if (jobState != null) jobState.setText("Đang dừng…");
        if (exporting != null) {
            exporting.cancel();
            exportDone(new IOException("Đã dừng"), null);
        }
    }

    private void begin(String message) {
        busy = true;
        stop = false;
        // tải video chạy ở màn hình chính, nơi không có khung soạn
        if (stopButton != null) stopButton.setVisibility(View.VISIBLE);
        if (editor != null) editor.setEnabled(false);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (status != null) status.setText(message);
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[] {Manifest.permission.POST_NOTIFICATIONS}, 1);
        notified = -1;
        JobService.start(this, message);
        showJobDialog(message);
    }

    /** Thẻ bo góc: tên việc, phần trăm, khung log cuộn được và nút Hủy. */
    private void showJobDialog(String message) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(22), dp(20), dp(22), dp(18));
        GradientDrawable back = rounded(CARD);
        back.setCornerRadius(dp(22));
        card.setBackground(back);
        jobTitle = label(message, 20);
        jobTitle.setTypeface(null, android.graphics.Typeface.BOLD);
        card.addView(jobTitle);
        jobState = label("Đang xử lý…", 14);
        jobState.setTextColor(DIM);
        card.addView(jobState);
        jobBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        jobBar.setMax(100);
        card.addView(jobBar, new LinearLayout.LayoutParams(-1, -2));
        jobLog = label("• " + message, 14);
        jobLog.setPadding(dp(14), dp(10), dp(14), dp(10));
        ScrollView scroll = new ScrollView(this);
        GradientDrawable box = rounded(BACK);
        box.setCornerRadius(dp(14));
        scroll.setBackground(box);
        scroll.setClipToOutline(true);
        scroll.addView(jobLog);
        LinearLayout.LayoutParams area = new LinearLayout.LayoutParams(-1, dp(280));
        area.setMargins(0, dp(8), 0, dp(14));
        card.addView(scroll, area);
        jobCancel = button("Hủy", this::cancelJob);
        GradientDrawable ring = rounded(Color.TRANSPARENT);
        ring.setCornerRadius(dp(24));
        ring.setStroke(dp(1), 0xFFE5603C);
        jobCancel.setBackground(ring);
        jobCancel.setTextColor(0xFFE5603C);
        card.addView(jobCancel, new LinearLayout.LayoutParams(-1, dp(48)));
        Dialog shown = new Dialog(this);  // giữ riêng: endJob bỏ jobDialog nhưng nút Đóng vẫn phải tắt được bảng
        jobHide = button("Ẩn", shown::dismiss);
        style(jobHide, Color.TRANSPARENT, DIM);
        card.addView(jobHide, new LinearLayout.LayoutParams(-1, -2));
        jobDialog = shown;
        jobDialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        jobDialog.setCancelable(false);
        jobDialog.setContentView(card);
        jobDialog.getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        jobDialog.show();
        jobDialog.getWindow().setLayout((int) (getResources().getDisplayMetrics().widthPixels * 0.9f), -2);
    }

    private void note(String line) {
        if (jobLog == null) return;
        ScrollView scroll = (ScrollView) jobLog.getParent();
        boolean atEnd = !scroll.canScrollVertically(1);  // đang kéo lên xem thì không giật xuống
        jobLog.append("\n• " + line);
        if (atEnd) scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
    }

    private void progress(String what, int percent) {
        if (!busy || stop) return;
        if (status != null) status.setText(what + " " + percent + "%");
        if (jobState != null) {
            jobState.setText(what + " " + percent + "%");
            jobBar.setProgress(percent);
        }
        if (bar != null) bar.setProgress(percent);
        if (percent != notified) {
            notified = percent;
            JobService.progress(this, what + " " + percent + "%", percent);
        }
        if (bar != null) bar.setVisibility(View.VISIBLE);
    }

    private void askLink() {
        EditText input = new EditText(this);
        input.setHint("Dán link Douyin, Bilibili, TikTok, YouTube");
        new AlertDialog.Builder(this).setTitle("Tải video").setView(input)
                .setMessage("Chỉ tải video bạn có quyền dùng.")
                .setPositiveButton("Tải", (d, w) -> {
                    String url = Downloader.link(input.getText().toString());
                    if (url == null) toast("Không thấy link"); else downloadVideo(url);
                })
                .setNegativeButton("Huỷ", null).show();
    }

    private void downloadVideo(String url) {
        if (busy) return;
        begin("Đang chuẩn bị tải…");
        new Thread(() -> {
            try {
                Downloader.Video got = Downloader.download(this, url,
                        done -> ui.post(() -> progress("Đang tải", done)), () -> stop);
                ui.post(() -> {
                    endJob("Đã lưu vào Movies/Ksub");
                    openProject(newProject(got.name, got.uri));
                });
            } catch (Throwable e) {
                ui.post(() -> endJob(stop ? "Đã dừng tải" : "Lỗi tải video: " + e.getMessage()));
            }
        }).start();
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
                    style, blurAreas(), volume(), voice().exists() ? Uri.fromFile(voice()) : null, level("voicevol", 100),
                    bgm().exists() ? Uri.fromFile(bgm()) : null, level("bgmvol", 30),
                    title.text.isEmpty() ? null : TitleView.render(title.text, title.size * h, w, title.font, title.fade),
                    new float[] {title.cx, title.cy}, title.bounce ? title.speed / 100f : 0, error -> exportDone(error, target));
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
        if (narrator != null) narrator.release();
        narrator = null;
        if (music != null) music.release();
        music = null;
        video = null;
        player = null;
        wanted = -1;
        if (timeline != null) timeline.release();
        timeline = null;
        box = null;
        blurBox = null;
        blurs.clear();
        title = null;
        textPanel = null;
        editor = null;
        project = null;
        menu = "main";
        track = Timeline.NONE;
        undo.clear();
        redo.clear();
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

    /** Hỏi kiểu dịch rồi mới dịch. only >= 0 thì chỉ dịch câu đó. */
    private void translate(int only) {
        SharedPreferences prefs = getSharedPreferences("settings", MODE_PRIVATE);
        List<String[]> presets;
        try (InputStream in = getAssets().open("prompts.md")) {
            presets = Cues.prompts(new String(readAll(in, 200_000), StandardCharsets.UTF_8));
        } catch (IOException e) {
            toast("Không đọc được danh sách prompt: " + e.getMessage());
            return;
        }
        List<String> names = new ArrayList<>();
        for (String[] p : presets) names.add(p[0]);
        names.add("Không dùng prompt");
        names.add("Tự viết prompt");
        String last = prefs.getString("style", "");
        int[] pick = {Math.max(0, names.indexOf(last))};
        new AlertDialog.Builder(this).setTitle("Kiểu dịch")
                .setSingleChoiceItems(names.toArray(new String[0]), pick[0], (d, which) -> pick[0] = which)
                .setPositiveButton("Dịch", (d, w) -> {
                    String name = names.get(pick[0]);
                    prefs.edit().putString("style", name).apply();
                    if (pick[0] == names.size() - 1) writePrompt(only);
                    else translate(only, name, pick[0] < presets.size() ? presets.get(pick[0])[1] : "");
                })
                .setNegativeButton("Huỷ", null).show();
    }

    private void writePrompt(int only) {
        SharedPreferences prefs = getSharedPreferences("settings", MODE_PRIVATE);
        EditText input = new EditText(this);
        input.setHint("Ví dụ: phim hài, xưng hô mày tao, giữ tên Hán Việt");
        input.setMinLines(4);
        input.setMaxLines(10);
        input.setText(prefs.getString("prompt", ""));
        new AlertDialog.Builder(this).setTitle("Prompt của bạn").setView(input)
                .setPositiveButton("Dịch", (d, w) -> {
                    String value = input.getText().toString().trim();
                    prefs.edit().putString("prompt", value).apply();
                    translate(only, "Tự viết", value);
                })
                .setNegativeButton("Huỷ", null).show();
    }

    private void translate(int only, String styleName, String style) {
        SharedPreferences prefs = getSharedPreferences("settings", MODE_PRIVATE);
        String key = prefs.getString("key", ""), model = prefs.getString("model", Gemini.DEFAULT_MODEL);
        if (key.isEmpty()) { toast("Chưa có Gemini API Key (tab Hệ thống)"); return; }
        String srt = checked();
        if (srt == null) return;
        String[] blocks = srt.split("\n\n");
        List<Integer> index = new ArrayList<>();
        List<String> source = new ArrayList<>();
        for (int i = 0; i < blocks.length; i++) {
            if (only >= 0 && i != only) continue;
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
                List<String> vi = Gemini.translate(key, model, style, source,
                        done -> {
                            if (stop) throw new IllegalStateException("Đã dừng");
                            ui.post(() -> {
                                progress("Đang dịch", 100 * done / source.size());
                                note("Xong batch " + (done + 49) / 50 + "/" + (source.size() + 49) / 50 + " (" + done + " câu)");
                            });
                        });
                for (int i = 0; i < vi.size(); i++) {
                    String[] lines = blocks[index.get(i)].split("\n", 3);
                    blocks[index.get(i)] = lines[0] + "\n" + lines[1] + "\n" + vi.get(i);
                }
                String out = String.join("\n\n", blocks) + "\n\n";
                StringBuilder pairs = new StringBuilder("DỊCH " + model + " (" + styleName + "):");
                for (int i = 0; i < vi.size(); i++)
                    pairs.append("\n#").append(index.get(i) + 1).append(' ').append(source.get(i)).append(" => ").append(vi.get(i));
                log(pairs.toString());
                ui.post(() -> {
                    endJob("Dịch xong");
                    // Activity có thể đã được tạo lại trong lúc dịch
                    if (editor != null && target.getParentFile().equals(project)) setSrt(out);
                    else write(target, out);
                });
            } catch (Exception e) {
                ui.post(() -> endJob("Lỗi: " + e.getMessage()));
            }
        }).start();
    }

    private void log(String line) {
        AppLog.add(this, line);
    }

    private void endJob(String message) {
        log(message);
        busy = false;
        JobService.finish(this, message);
        note(message);
        if (jobDialog != null && jobDialog.isShowing()) {
            jobTitle.setText("Kết thúc");
            jobState.setText(message);
            jobCancel.setVisibility(View.GONE);
            jobHide.setText("Đóng");
        }
        jobDialog = null;
        jobState = null;
        jobLog = null;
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
                    setSrt(new String(readAll(in, 1_000_000), StandardCharsets.UTF_8));
                }
            } else if (request == PICK_SRT) {
                try (InputStream in = getContentResolver().openInputStream(uri)) {
                    String text = new String(readAll(in, 1_000_000), StandardCharsets.UTF_8);
                    openProject(newProject(displayName(uri), null));
                    setSrt(text);
                }
            } else if (request == PICK_MUSIC && project != null) {
                // shortcut: chép ngay trên luồng giao diện, file nhạc rất lớn sẽ khựng
                try (InputStream in = getContentResolver().openInputStream(uri)) {
                    java.nio.file.Files.copy(in, bgm().toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                }
                reopen();
            } else if (request == SAVE_COVER) {
                writeCover(uri);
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

    private static final List<String> CARRIED = Arrays.asList("volume", "voicevol", "bgmvol", "style", "blur", "title", "region");

    private File lastSettings() {
        File dir = new File(getFilesDir(), "last");
        dir.mkdirs();
        return dir;
    }

    private void write(File file, String text) {
        try {
            File tmp = new File(file.getPath() + ".tmp");
            Files.write(tmp.toPath(), text.getBytes(StandardCharsets.UTF_8));
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
            File last = lastSettings();
            if (CARRIED.contains(file.getName()) && !last.equals(file.getParentFile()))
                write(new File(last, file.getName()), text);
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
