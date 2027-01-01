package vn.ksub.editor;

import java.util.ArrayList;
import java.util.List;

/** javac -d /tmp/t app/src/main/java/vn/ksub/editor/Cues.java test/CuesTest.java && java -cp /tmp/t vn.ksub.editor.CuesTest */
class CuesTest {
    static void check(boolean ok) { if (!ok) throw new AssertionError(); }

    public static void main(String[] args) {
        List<long[]> t = new ArrayList<>();
        List<String> s = new ArrayList<>();
        check(Cues.add(t, s, 1000, 10000, "a b c d") == 0 && t.get(0)[1] == 3000);
        check(Cues.add(t, s, 2000, 10000, "x") == -1);
        check(Cues.add(t, s, 900, 10000, "x") == -1);
        check(Cues.add(t, s, 9900, 10000, "x") == -1);
        check(Cues.add(t, s, 5000, 10000, "e") == 1);
        check(!Cues.split(t, s, 0, 1100));
        check(Cues.split(t, s, 0, 2000) && s.get(0).equals("a b") && s.get(1).equals("c d") && t.get(1)[0] == 2000);
        check(Cues.drag(t, 2, 1, -9999, 10000)[0] == 3000);
        check(Cues.drag(t, 2, 1, 9999, 10000)[1] == 10000);
        check(Cues.drag(t, 2, 2, 9999, 10000)[0] == 6800);
        check(Cues.drag(t, 1, 3, 9999, 10000)[1] == 5000);
        check(Math.abs(Cues.bounce(.5f, .1f, .1f, 0) - .5f) < 1e-5);
        check(Math.abs(Cues.bounce(.5f, .1f, .1f, 5) - .8f) < 1e-5);   // chạm mép phải rồi dội lại
        check(Math.abs(Cues.bounce(.5f, .1f, .1f, 16) - .5f) < 1e-5);  // hết một vòng
        check(Cues.bounce(.5f, .6f, .1f, 3) == .5f);
        float[] low = {0, .75f, 1, 1};  // dải đáy của video dọc quay 90 độ nằm ở mép phải khung gốc
        check(java.util.Arrays.equals(Cues.unrotate(low, 90), new float[] {.75f, 0, 1, 1}));
        check(java.util.Arrays.equals(Cues.unrotate(low, 270), new float[] {0, 0, .25f, 1}));
        check(java.util.Arrays.equals(Cues.unrotate(low, 180), new float[] {0, 0, 1, .25f}));
        check(Cues.snap(.51f) == .5f && Cues.snap(.6f) == .6f && Cues.snap(1.2f) == 1);
        int[] dark = new int[90 * 30], words = new int[90 * 30];
        for (int y = 0; y < 30; y++) for (int x = 0; x < 90; x++) words[y * 90 + x] = x % 12 < 4 ? 0xFFFFFFFF : 0xFF000000;
        boolean[] a = Cues.textMask(words, 90, 30), none = Cues.textMask(dark, 90, 30);
        check(Cues.compare(a, a.clone()) == 1 && Cues.compare(a, none) == -1 && Cues.compare(none, none.clone()) == 0);
        check(Cues.compare(null, a) == -1);
        List<String[]> p = Cues.prompts("# x\n---\n## 1. Prompt dịch phim tu tiên\n\nNội dung A\n\n*===*\n\n## 2. Prompt dịch phim drama\nB\n");
        check(p.size() == 2 && p.get(0)[0].equals("Phim tu tiên") && p.get(0)[1].equals("Nội dung A") && p.get(1)[1].equals("B"));
        boolean[] band = new boolean[10 * 40];  // chữ ở hàng 20..29, một vệt nhiễu ở hàng 2
        for (int y = 20; y < 30; y++) for (int x = 0; x < 6; x++) band[y * 10 + x] = true;
        for (int x = 0; x < 4; x++) band[2 * 10 + x] = true;
        check(java.util.Arrays.equals(Cues.textRows(band, 10), new int[] {18, 32}));
        check(Cues.textRows(new boolean[400], 10) == null);
        boolean[] line = new boolean[60 * 6];  // vệt nhiễu ở cột 1, chữ ở cột 30..49
        for (int y = 0; y < 6; y++) { line[y * 60 + 1] = true; for (int x = 30; x < 50; x++) line[y * 60 + x] = true; }
        check(java.util.Arrays.equals(Cues.textCols(line, 60, 0, 6), new int[] {27, 53}));
        check(java.util.Arrays.equals(Cues.solid(new String[] {"一", "话", "啊", "埼"},
                new float[] {.4f, .99f, .98f, .04f}, 4), new int[] {1, 3}));
        check(java.util.Arrays.equals(Cues.solid(new String[] {"说", "话", "那"},
                new float[] {.59f, .99f, .59f}, 3), new int[] {0, 3}));
        check(java.util.Arrays.equals(Cues.solid(new String[] {"一"}, new float[] {.2f}, 1), new int[] {0, 1}));
        java.util.List<float[]> r = Cues.regions(".1 .2 .3 .4 .6\n.1 .2 .3 .4 .5 2\n");
        check(r.size() == 2 && r.get(0)[5] == 0 && r.get(1)[5] == 2 && Cues.regions("").isEmpty());
        System.out.println("Cues OK");
    }
}
