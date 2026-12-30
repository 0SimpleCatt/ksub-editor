package vn.ksub.editor;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Toast;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

public class MainActivity extends Activity {
    static { System.loadLibrary("ksub"); }

    private static native String checkSrt(String input);

    private static final int OPEN = 1, SAVE = 2;
    private EditText editor;
    private String pending;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setFitsSystemWindows(true);
        LinearLayout bar = new LinearLayout(this);
        bar.addView(button("Mở SRT", () -> startActivityForResult(
                new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), OPEN)));
        bar.addView(button("Kiểm tra & Lưu", this::save));
        root.addView(bar);
        editor = new EditText(this);
        editor.setId(android.R.id.edit);  // có id thì Android giữ chữ khi xoay màn hình
        editor.setHint("Mở file SRT hoặc dán phụ đề vào đây");
        editor.setGravity(Gravity.TOP);
        root.addView(editor, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);
        if (state != null) pending = state.getString("pending");
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString("pending", pending);
    }

    private Button button(String label, Runnable action) {
        Button b = new Button(this);
        b.setText(label);
        b.setOnClickListener(v -> action.run());
        return b;
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    private void save() {
        String result = checkSrt(editor.getText().toString());
        if (!result.startsWith("OK\n")) { toast(result.substring(4)); return; }
        pending = result.substring(3);
        if (pending.isEmpty()) { toast("Chưa có phụ đề"); return; }
        startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/x-subrip").putExtra(Intent.EXTRA_TITLE, "ksub.srt"), SAVE);
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        if (result != RESULT_OK || data == null) return;
        Uri uri = data.getData();
        try {
            if (request == OPEN) {
                ByteArrayOutputStream buffer = new ByteArrayOutputStream();
                try (InputStream in = getContentResolver().openInputStream(uri)) {
                    byte[] chunk = new byte[8192];
                    for (int n; (n = in.read(chunk)) > 0; ) {
                        buffer.write(chunk, 0, n);
                        if (buffer.size() > 1_000_000) throw new Exception("File quá lớn để là phụ đề");
                    }
                }
                editor.setText(new String(buffer.toByteArray(), StandardCharsets.UTF_8));
            } else {
                try (OutputStream out = getContentResolver().openOutputStream(uri, "wt")) {
                    out.write(pending.getBytes(StandardCharsets.UTF_8));
                }
                toast("Đã lưu");
            }
        } catch (Exception e) {
            toast("Lỗi: " + e.getMessage());
        }
    }
}
