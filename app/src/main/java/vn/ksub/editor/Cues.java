package vn.ksub.editor;

import java.util.Arrays;
import java.util.List;

/** Sửa danh sách câu (times: {bắt đầu, kết thúc} ms, xếp theo thời gian). Java thuần để kiểm thử được. */
final class Cues {
    static final long MIN = 200;

    /** Thêm câu dài tối đa 2 giây tại mốc at; trả về vị trí, hoặc -1 nếu không còn chỗ. */
    static int add(List<long[]> times, List<String> texts, long at, long duration, String text) {
        int i = 0;
        while (i < times.size() && times.get(i)[0] <= at) i++;
        if (i > 0 && times.get(i - 1)[1] > at) return -1;
        long end = Math.min(at + 2000, i < times.size() ? times.get(i)[0] : duration);
        if (end - at < MIN) return -1;
        times.add(i, new long[] {at, end});
        texts.add(i, text);
        return i;
    }

    /** Tách câu i tại mốc at, chia chữ theo tỉ lệ thời gian. */
    static boolean split(List<long[]> times, List<String> texts, int i, long at) {
        long start = times.get(i)[0], end = times.get(i)[1];
        if (at - start < MIN || end - at < MIN) return false;
        String[] words = texts.get(i).split(" ");
        String first = texts.get(i), second = first;
        if (words.length > 1) {
            int cut = (int) Math.max(1, Math.min(words.length - 1, Math.round((double) words.length * (at - start) / (end - start))));
            first = String.join(" ", Arrays.copyOfRange(words, 0, cut));
            second = String.join(" ", Arrays.copyOfRange(words, cut, words.length));
        }
        times.set(i, new long[] {start, at});
        times.add(i + 1, new long[] {at, end});
        texts.set(i, first);
        texts.add(i + 1, second);
        return true;
    }

    /** Toạ độ tâm (0..1) của vật nảy giữa hai mép: xuất phát tại start, nửa bề rộng half. */
    static float bounce(float start, float half, float speed, float seconds) {
        float span = 1 - 2 * half;
        if (span <= 0) return .5f;
        float p = (Math.max(0, Math.min(span, start - half)) + speed * seconds) % (2 * span);
        return half + (p > span ? 2 * span - p : p);
    }

    /** Đọc file prompt: mỗi mục là "## số. tên" rồi nội dung, kết thúc ở *===*. Trả về {tên, nội dung}. */
    static List<String[]> prompts(String markdown) {
        List<String[]> out = new java.util.ArrayList<>();
        String[] parts = markdown.replace("\r", "").split("\n## ");
        for (int i = 1; i < parts.length; i++) {
            int line = parts[i].indexOf('\n'), end = parts[i].indexOf("*===*");
            if (line < 0) continue;
            String name = parts[i].substring(0, line).replaceFirst("^\\d+\\.\\s*(Prompt dịch )?", "").trim();
            String body = parts[i].substring(line, end < 0 ? parts[i].length() : end).trim();
            out.add(new String[] {Character.toUpperCase(name.charAt(0)) + name.substring(1), body});
        }
        return out;
    }

    /** Hít vào giữa khung khi kéo gần tới. */
    static float snap(float v) {
        return Math.abs(v - .5f) < .025f ? .5f : Math.max(0, Math.min(1, v));
    }

    /** "Dấu vân tay" chữ trong vùng phụ đề: điểm rất sáng nằm sát viền rất tối. */
    static boolean[] textMask(int[] argb, int w, int h) {
        boolean[] mask = new boolean[((w + 2) / 3) * ((h + 2) / 3)];
        int i = 0;
        for (int y = 0; y < h; y += 3)
            for (int x = 0; x < w; x += 3, i++)
                mask[i] = light(argb[y * w + x]) > 200 && (light(argb[y * w + Math.max(0, x - 4)]) < 70
                        || light(argb[y * w + Math.min(w - 1, x + 4)]) < 70
                        || light(argb[Math.max(0, y - 4) * w + x]) < 70
                        || light(argb[Math.min(h - 1, y + 4) * w + x]) < 70);
        return mask;
    }

    private static int light(int p) {
        return (((p >> 16) & 255) * 3 + ((p >> 8) & 255) * 6 + (p & 255)) / 10;
    }

    /**
     * Tìm dải hàng có chữ trong mask (cols điểm một hàng). Trả về {hàng đầu, hàng sau cuối} đã chừa lề,
     * hoặc null nếu không rõ. Khung quét cao hơn chữ nhiều thì model đọc ra chữ rác nên phải cắt sát.
     */
    static int[] textRows(boolean[] mask, int cols) {
        int rows = mask.length / cols, peak = 0;
        int[] count = new int[rows];
        for (int i = 0; i < rows * cols; i++)
            if (mask[i]) peak = Math.max(peak, ++count[i / cols]);
        int min = Math.max(3, peak / 5), start = -1, last = -1, sum = 0, best = 0;
        int[] found = null;
        for (int y = 0; y <= rows; y++) {
            boolean on = y < rows && count[y] >= min;
            if (start >= 0 && (y == rows || on && y - last > 3)) {  // hết một dải
                if (sum > best && last - start >= 3) {
                    best = sum;
                    found = new int[] {start, last + 1};
                }
                start = -1;
            }
            if (on) {
                if (start < 0) { start = y; sum = 0; }
                last = y;
                sum += count[y];
            }
        }
        if (found == null) return null;
        int pad = Math.max(2, (found[1] - found[0]) / 4);
        return new int[] {Math.max(0, found[0] - pad), Math.min(rows, found[1] + pad)};
    }

    /**
     * Trong dải hàng [top, bottom), tìm cụm cột chứa chữ để bỏ vệt nền hai bên (hay bị đọc thành "一").
     * Khe hẹp hơn 1,5 lần chiều cao dải vẫn tính là cùng một câu. Trả về {cột đầu, cột sau cuối}, hoặc null.
     */
    static int[] textCols(boolean[] mask, int cols, int top, int bottom) {
        int gap = Math.max(4, (bottom - top) * 3 / 2), start = -1, last = -1, sum = 0, best = 0;
        int[] found = null;
        for (int x = 0; x <= cols; x++) {
            int n = 0;
            for (int y = top; x < cols && y < bottom; y++) if (mask[y * cols + x]) n++;
            if (start >= 0 && (x == cols || n > 0 && x - last > gap)) {
                if (sum > best) {
                    best = sum;
                    found = new int[] {start, last + 1};
                }
                start = -1;
            }
            if (n > 0) {
                if (start < 0) { start = x; sum = 0; }
                last = x;
                sum += n;
            }
        }
        if (found == null) return null;
        int pad = (bottom - top) / 2;  // chừa rộng để không mất chữ đầu, cuối
        return new int[] {Math.max(0, found[0] - pad), Math.min(cols, found[1] + pad)};
    }

    /**
     * Vệt nền ở hai mép hay bị đọc thành một chữ lạ. Trả về {đầu, sau cuối} của đoạn giữ lại.
     * Chữ thật ở mép cũng có lúc điểm 0,5–0,6 (说, 那, 脉) nên chỉ bỏ khi điểm cực thấp,
     * hoặc điểm thấp và đúng là loại rác hay gặp: 一, 人, chữ Latin, số.
     */
    static int[] solid(String[] found, float[] prob, int n) {
        int from = 0, to = n;
        while (to - from > 1 && junk(found[from], prob[from])) from++;
        while (to - from > 1 && junk(found[to - 1], prob[to - 1])) to--;
        return new int[] {from, to};
    }

    private static boolean junk(String c, float p) {
        return p < .3f || p < .6f && c.matches("[一人A-Za-z0-9]");
    }

    /** 1 = chắc chắn vẫn chữ cũ, -1 = chữ đã đổi, 0 = không đủ viền chữ để biết. */
    static int compare(boolean[] a, boolean[] b) {
        if (a == null || a.length != b.length) return -1;
        int either = 0, differ = 0;
        for (int i = 0; i < a.length; i++) {
            if (a[i] || b[i]) either++;
            if (a[i] != b[i]) differ++;
        }
        if (either < 30) return 0;
        return differ < either * .2f ? 1 : -1;
    }

    /** Đổi vùng {trái, trên, phải, dưới} trên hình đã xoay về toạ độ của khung gốc chưa xoay. */
    static float[] unrotate(float[] a, int rotation) {
        if (rotation == 90) return new float[] {a[1], 1 - a[2], a[3], 1 - a[0]};
        if (rotation == 180) return new float[] {1 - a[2], 1 - a[3], 1 - a[0], 1 - a[1]};
        if (rotation == 270) return new float[] {1 - a[3], a[0], 1 - a[1], a[2]};
        return a;
    }

    /** Khoảng mới của câu i khi kéo: mode 1 dời cả câu, 2 kéo đầu, 3 kéo đuôi; không đè câu bên cạnh. */
    static long[] drag(List<long[]> times, int i, int mode, long delta, long duration) {
        long start = times.get(i)[0], end = times.get(i)[1];
        long low = i > 0 ? times.get(i - 1)[1] : 0;
        long high = i + 1 < times.size() ? times.get(i + 1)[0] : duration;
        if (mode == 1) delta = Math.max(Math.min(0, low - start), Math.min(Math.max(0, high - end), delta));
        if (mode == 2) return new long[] {Math.max(Math.min(start, low), Math.min(end - MIN, start + delta)), end};
        if (mode == 3) return new long[] {start, Math.min(Math.max(end, high), Math.max(start + MIN, end + delta))};
        return new long[] {start + delta, end + delta};
    }

    /** File vùng mờ: mỗi dòng "trái trên phải dưới độ_mờ [loại]"; thiếu loại là kính lỏng (bản cũ). */
    static java.util.List<float[]> regions(String saved) {
        java.util.List<float[]> all = new java.util.ArrayList<>();
        for (String line : saved.split("\n")) {
            String[] p = line.trim().split(" ");
            if (p.length < 5) continue;
            float[] r = new float[6];
            for (int i = 0; i < Math.min(6, p.length); i++) r[i] = Float.parseFloat(p[i]);
            all.add(r);
        }
        return all;
    }
}
