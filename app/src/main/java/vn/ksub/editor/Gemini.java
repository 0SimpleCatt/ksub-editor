package vn.ksub.editor;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.function.IntConsumer;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

final class Gemini {
    static final String DEFAULT_MODEL = "gemini-3.8-flash";
    private static final String API = "https://generativelanguage.googleapis.com/v1beta/models/";
    // luôn gửi kèm prompt người dùng chọn, nếu không câu trả lời sẽ không ghép lại đúng câu được
    private static final String FORMAT = "Dịch phụ đề tiếng Trung sang tiếng Việt. "
            + "Đầu vào là mảng {id, zh}. Trả về mảng JSON {id, vi}, đủ mọi id, không gộp hay tách câu. "
            + "Chữ Trung có thể do OCR đọc nhầm chữ gần giống hình (ví dụ 材长 là 村长) hoặc dính ký tự rác: "
            + "dựa vào các câu xung quanh mà hiểu đúng.";

    static void test(String key, String model) throws IOException, JSONException {
        if (key.isEmpty()) throw new IOException("Chưa có API Key");
        request(key, model, null);
    }

    static List<String> translate(String key, String model, String style, List<String> source, IntConsumer progress)
            throws IOException, JSONException, InterruptedException {
        List<String> result = new ArrayList<>();
        for (int from = 0; from < source.size(); from += 50) {
            int to = Math.min(from + 50, source.size());
            result.addAll(batch(key, model, style, source.subList(from, to)));
            progress.accept(to);
        }
        return result;
    }

    private static List<String> batch(String key, String model, String style, List<String> lines)
            throws IOException, JSONException, InterruptedException {
        JSONArray input = new JSONArray();
        for (int i = 0; i < lines.size(); i++) input.put(new JSONObject().put("id", i).put("zh", lines.get(i)));
        JSONObject body = new JSONObject()
                .put("systemInstruction", parts(style.isEmpty() ? FORMAT : style + "\n\n" + FORMAT))
                .put("contents", new JSONArray().put(parts(input.toString()).put("role", "user")))
                .put("generationConfig", new JSONObject().put("responseMimeType", "application/json"));
        String[] vi = new String[lines.size()];
        JSONArray items = generate(key, model, body);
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

    /** Đọc chữ trong từng ảnh; kết quả cùng thứ tự, "" nếu ảnh không có phụ đề. */
    static List<String> ocr(String key, String model, List<byte[]> jpegs)
            throws IOException, JSONException, InterruptedException {
        JSONArray content = new JSONArray().put(new JSONObject().put("text",
                "Mỗi ảnh là vùng phụ đề cắt từ một khung hình phim Trung Quốc. Chép nguyên văn chữ phụ đề, "
                + "không dịch, không đoán. Ảnh không có phụ đề thì text rỗng. Trả về mảng {id, text}, đủ mọi id."));
        for (int i = 0; i < jpegs.size(); i++) {
            content.put(new JSONObject().put("text", "id " + i));
            content.put(new JSONObject().put("inlineData", new JSONObject().put("mimeType", "image/jpeg")
                    .put("data", Base64.getEncoder().encodeToString(jpegs.get(i)))));
        }
        JSONArray items = generate(key, model, new JSONObject()
                .put("contents", new JSONArray().put(new JSONObject().put("role", "user").put("parts", content)))
                .put("generationConfig", new JSONObject().put("responseMimeType", "application/json")));
        String[] texts = new String[jpegs.size()];
        for (int i = 0; i < items.length(); i++) {
            JSONObject item = items.getJSONObject(i);
            int id = item.getInt("id");
            if (id >= 0 && id < texts.length) texts[id] = item.optString("text").replaceAll("\\s+", " ").trim();
        }
        for (String t : texts) if (t == null) throw new IOException("Gemini bỏ sót ảnh, bấm Bắt đầu để chạy tiếp");
        return Arrays.asList(texts);
    }

    /** Gọi generateContent, chờ rồi thử lại khi quá hạn mức, trả về mảng JSON trong câu trả lời. */
    private static JSONArray generate(String key, String model, JSONObject body)
            throws IOException, JSONException, InterruptedException {
        // model Gemini 3 mặc định suy nghĩ lâu, dễ quá thời gian chờ
        if (model.startsWith("gemini-3")) body.getJSONObject("generationConfig")
                .put("thinkingConfig", new JSONObject().put("thinkingLevel", "low"));
        for (int attempt = 0; ; attempt++) {
            try {
                JSONArray answer = request(key, model + ":generateContent", body)
                        .getJSONArray("candidates").getJSONObject(0).getJSONObject("content").getJSONArray("parts");
                StringBuilder text = new StringBuilder();
                for (int i = 0; i < answer.length(); i++) {
                    JSONObject part = answer.getJSONObject(i);
                    if (!part.optBoolean("thought")) text.append(part.optString("text"));
                }
                return new JSONArray(text.toString());
            } catch (IOException e) {
                String m = String.valueOf(e.getMessage());
                boolean slow = e instanceof SocketTimeoutException;
                if (attempt >= 3 || !(slow || m.contains(" 429") || m.contains(" 500") || m.contains(" 503"))) {
                    if (slow) throw new IOException("Gemini phản hồi quá lâu. Kiểm tra mạng hoặc chọn OCR ONNX");
                    throw e;
                }
                Thread.sleep(15_000L << attempt);
            }
        }
    }

    private static JSONObject parts(String text) throws JSONException {
        return new JSONObject().put("parts", new JSONArray().put(new JSONObject().put("text", text)));
    }

    private static JSONObject request(String key, String path, JSONObject body) throws IOException, JSONException {
        HttpURLConnection c = (HttpURLConnection) new URL(API + path).openConnection();
        try {
            c.setConnectTimeout(30_000);
            c.setReadTimeout(120_000);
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
