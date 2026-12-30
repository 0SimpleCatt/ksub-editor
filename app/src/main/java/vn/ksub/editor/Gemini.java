package vn.ksub.editor;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

final class Gemini {
    static final String DEFAULT_MODEL = "gemini-3.8-flash";
    private static final String API = "https://generativelanguage.googleapis.com/v1beta/models/";
    private static final String PROMPT = "Dịch phụ đề phim hoạt hình Trung Quốc sang tiếng Việt tự nhiên, "
            + "xưng hô nhất quán, tên riêng và chiêu thức dùng âm Hán Việt, câu ngắn gọn để lồng tiếng. "
            + "Đầu vào là mảng {id, zh}. Trả về mảng {id, vi}, đủ mọi id.";

    static void test(String key, String model) throws IOException, JSONException {
        if (key.isEmpty()) throw new IOException("Chưa có API Key");
        request(key, model, null);
    }

    static List<String> translate(String key, String model, List<String> source, IntConsumer progress)
            throws IOException, JSONException {
        List<String> result = new ArrayList<>();
        for (int from = 0; from < source.size(); from += 40) {
            int to = Math.min(from + 40, source.size());
            result.addAll(batch(key, model, source.subList(from, to)));
            progress.accept(to);
        }
        return result;
    }

    private static List<String> batch(String key, String model, List<String> lines) throws IOException, JSONException {
        JSONArray input = new JSONArray();
        for (int i = 0; i < lines.size(); i++) input.put(new JSONObject().put("id", i).put("zh", lines.get(i)));
        JSONObject body = new JSONObject()
                .put("systemInstruction", parts(PROMPT))
                .put("contents", new JSONArray().put(parts(input.toString()).put("role", "user")))
                .put("generationConfig", new JSONObject().put("responseMimeType", "application/json"));
        JSONArray answer = request(key, model + ":generateContent", body)
                .getJSONArray("candidates").getJSONObject(0).getJSONObject("content").getJSONArray("parts");
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < answer.length(); i++) {
            JSONObject part = answer.getJSONObject(i);
            if (!part.optBoolean("thought")) text.append(part.optString("text"));
        }
        String[] vi = new String[lines.size()];
        JSONArray items = new JSONArray(text.toString());
        for (int i = 0; i < items.length(); i++) {
            JSONObject item = items.getJSONObject(i);
            int id = item.getInt("id");
            // gộp dòng: xuống dòng trống sẽ làm hỏng SRT
            String line = item.getString("vi").trim().replaceAll("\\s+", " ");
            if (id >= 0 && id < vi.length && !line.isEmpty()) vi[id] = line;
        }
        List<String> out = new ArrayList<>();
        for (String line : vi) {
            if (line == null) throw new IOException("Gemini bỏ sót câu, hãy bấm Dịch lại");
            out.add(line);
        }
        return out;
    }

    private static JSONObject parts(String text) throws JSONException {
        return new JSONObject().put("parts", new JSONArray().put(new JSONObject().put("text", text)));
    }

    private static JSONObject request(String key, String path, JSONObject body) throws IOException, JSONException {
        HttpURLConnection c = (HttpURLConnection) new URL(API + path).openConnection();
        try {
            c.setConnectTimeout(30_000);
            c.setReadTimeout(180_000);
            c.setRequestProperty("x-goog-api-key", key);
            if (body != null) {
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/json");
                try (OutputStream out = c.getOutputStream()) {
                    out.write(body.toString().getBytes(StandardCharsets.UTF_8));
                }
            }
            int code = c.getResponseCode();
            if (code != 200) throw new IOException("Gemini báo lỗi " + code
                    + (code == 429 ? " (hết hạn mức, thử lại sau)" : code == 404 ? " (sai tên model)" : " (kiểm tra key)"));
            try (InputStream in = c.getInputStream()) {
                return new JSONObject(new String(MainActivity.readAll(in, 5_000_000), StandardCharsets.UTF_8));
            }
        } finally {
            c.disconnect();
        }
    }
}
