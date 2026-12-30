package vn.ksub.editor;

import android.app.Activity;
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
import android.widget.MediaController;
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

    private static final int PICK_VIDEO = 1, OPEN_SRT = 2, SAVE_SRT = 3;
    private static final int ACCENT = 0xFFFF7A9E;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private FrameLayout page;
    private LinearLayout tabs;
    private File project;          // dự án đang mở, null khi ở màn hình chính
    private EditText editor;
    private VideoView video;
    private TextView subtitle, status;
    private List<long[]> times = new ArrayList<>();
    private List<String> texts = new ArrayList<>();
    private boolean busy;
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
            ui.postDelayed(this, 200);
        }
    };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout root = column();
        root.setFitsSystemWindows(true);
        page = new FrameLayout(this);
        root.addView(page, new LinearLayout.LayoutParams(-1, 0, 1));
        tabs = new LinearLayout(this);
        String[] names = {"Chỉnh sửa", "Công cụ", "Hệ thống"};
        for (int i = 0; i < names.length; i++) {
            int index = i;
            tabs.addView(button(names[i], () -> showTab(index)), new LinearLayout.LayoutParams(0, -2, 1));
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
    public void onBackPressed() {
        if (busy) toast("Đang dịch, đợi xong đã");
        else if (project != null) { persist(); showTab(tab); }
        else super.onBackPressed();
    }

    // ---------- Màn hình chính ----------

    private void showTab(int index) {
        if (busy) { toast("Đang dịch, đợi xong đã"); return; }
        persist();
        closeEditor();
        tab = index;
        tabs.setVisibility(View.VISIBLE);
        for (int i = 0; i < tabs.getChildCount(); i++)
            ((Button) tabs.getChildAt(i)).setTextColor(i == index ? ACCENT : Color.LTGRAY);
        LinearLayout list = column();
        list.setPadding(32, 32, 32, 32);
        TextView title = label("Ksub Editor", 26);
        title.setTextColor(ACCENT);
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
        list.addView(button("＋ Dự án mới (chọn video)", () -> startActivityForResult(
                new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("video/*"),
                PICK_VIDEO)));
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
            list.addView(b);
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
        String uri = read(new File(dir, "video"));
        if (!uri.isEmpty()) {
            FrameLayout stage = new FrameLayout(this);
            video = new VideoView(this);
            MediaController controls = new MediaController(this);
            controls.setAnchorView(stage);
            video.setMediaController(controls);
            video.setOnErrorListener((p, a, b) -> { toast("Không phát được video này"); return true; });
            video.setOnPreparedListener(p -> video.seekTo(1));
            video.setVideoURI(Uri.parse(uri));
            stage.addView(video, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
            subtitle = label("", 18);
            subtitle.setTextColor(Color.WHITE);
            subtitle.setShadowLayer(6, 0, 0, Color.BLACK);
            subtitle.setGravity(Gravity.CENTER);
            stage.addView(subtitle, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
            screen.addView(stage, new LinearLayout.LayoutParams(-1, 0, 2));
        }
        LinearLayout bar = new LinearLayout(this);
        addAction(bar, "Nhập SRT", () -> startActivityForResult(
                new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), OPEN_SRT));
        addAction(bar, "Dịch Gemini", this::translate);
        addAction(bar, "Xuất SRT", this::export);
        screen.addView(bar);
        status = label(read(new File(dir, "name")), 13);
        screen.addView(status);
        editor = new EditText(this);
        editor.setHint("Nhập file SRT hoặc dán phụ đề vào đây");
        editor.setGravity(Gravity.TOP);
        editor.setText(read(new File(dir, "sub.srt")));
        screen.addView(editor, new LinearLayout.LayoutParams(-1, 0, 3));
        page.removeAllViews();
        page.addView(screen);
        refreshCues();
        if (video != null) ui.post(tick);
    }

    private void addAction(LinearLayout bar, String text, Runnable action) {
        bar.addView(button(text, () -> { if (!busy) action.run(); }), new LinearLayout.LayoutParams(0, -2, 1));
    }

    private void closeEditor() {
        ui.removeCallbacks(tick);
        if (video != null) video.stopPlayback();
        video = null;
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
        busy = true;
        editor.setEnabled(false);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        status.setText("Đang dịch " + source.size() + " câu…");
        File target = new File(project, "sub.srt");
        new Thread(() -> {
            try {
                List<String> vi = Gemini.translate(key, model, source,
                        done -> ui.post(() -> status.setText("Đã dịch " + done + "/" + source.size())));
                for (int i = 0; i < vi.size(); i++) {
                    String[] lines = blocks[index.get(i)].split("\n", 3);
                    blocks[index.get(i)] = lines[0] + "\n" + lines[1] + "\n" + vi.get(i);
                }
                String out = String.join("\n\n", blocks) + "\n\n";
                ui.post(() -> {
                    write(target, out);
                    finishTranslate("Dịch xong");
                    // Activity có thể đã được tạo lại trong lúc dịch
                    if (editor != null && target.getParentFile().equals(project)) { editor.setText(out); refreshCues(); }
                });
            } catch (Exception e) {
                ui.post(() -> finishTranslate("Lỗi: " + e.getMessage()));
            }
        }).start();
    }

    private void finishTranslate(String message) {
        busy = false;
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
        b.setOnClickListener(v -> action.run());
        return b;
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }
}
