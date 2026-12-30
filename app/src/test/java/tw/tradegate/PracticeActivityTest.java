package tw.tradegate;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.os.Bundle;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.shadows.ShadowAlertDialog;
import org.robolectric.shadows.ShadowLog;

import tw.tradegate.core.Kv;
import tw.tradegate.core.board.Words;
import tw.tradegate.core.practice.Make;
import tw.tradegate.core.practice.Score;
import tw.tradegate.rules.Bar;
import tw.tradegate.rules.MidTerm;
import tw.tradegate.rules.RuleConfig;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@RunWith(RobolectricTestRunner.class)
public class PracticeActivityTest {
    private static final class MemoryKv implements Kv {
        final Map<String, String> map = new HashMap<>();
        boolean full;

        @Override
        public synchronized String get(String key) {
            return map.get(key);
        }

        @Override
        public synchronized void put(String key, String value) {
            if (full) throw new java.io.UncheckedIOException(new IOException("full"));
            map.put(key, value);
        }
    }

    private final MemoryKv kv = new MemoryKv();
    private static final Map<String, String> SAVED = new HashMap<>();

    @Before
    public void setUp() {
        use(1);
    }

    @After
    public void tearDown() {
        PracticeGame.randoms = java.security.SecureRandom::new;
        App.replace(null);
    }

    private void use(long seed) {
        // 小的種子第一個 nextBoolean 都是 true，會只出訊號題，所以先打散
        Random r = new Random(seed * 0x9E3779B97F4A7C15L);
        PracticeGame.randoms = () -> r;
        App.replace(new App(kv, () -> 1_798_600_000_000L, url -> {
            throw new IOException("offline");
        }, null, 0));
    }

    private void fill() {
        for (String s : RuleConfig.TESTED) kv.map.put("data.daily." + s, SAVED.computeIfAbsent(s, PracticeActivityTest::saved));
    }

    private static String saved(String symbol) {
        try {
            JSONArray a = new JSONArray();
            for (Bar b : Make.fixture(symbol, 1000)) {
                a.put(new JSONArray().put(b.openTime).put(b.open).put(b.high).put(b.low).put(b.close).put(1e8));
            }
            return new JSONObject().put("v", a).put("at", 1).put("vs", 1).put("ts", 1).toString();
        } catch (org.json.JSONException e) {
            throw new AssertionError(e);
        }
    }

    private static ActivityController<PracticeActivity> open() {
        ActivityController<PracticeActivity> c = Robolectric.buildActivity(PracticeActivity.class).setup();
        ready(c.get());
        return c;
    }

    private static void ready(PracticeActivity a) {
        for (int i = 0; i < 1000; i++) {
            idle();
            if (!text(a).contains("正在出題")) return;
            try {
                Thread.sleep(10);
            } catch (InterruptedException e) {
                throw new AssertionError(e);
            }
        }
        throw new AssertionError("一直沒有出題");
    }

    private static void idle() {
        Shadows.shadowOf(Looper.getMainLooper()).idle();
    }

    private static void each(View v, Consumer<View> f) {
        f.accept(v);
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) each(((ViewGroup) v).getChildAt(i), f);
    }

    /** 畫面上看得到、聽得到、或掛在元件上的所有字。 */
    private static String text(PracticeActivity a) {
        StringBuilder s = new StringBuilder().append(a.getTitle()).append('\n');
        each(a.getWindow().getDecorView(), v -> {
            if (v instanceof TextView) s.append(((TextView) v).getText()).append('\n').append(((TextView) v).getHint()).append('\n');
            s.append(v.getContentDescription()).append('\n').append(v.getTag()).append('\n').append(v.getTooltipText()).append('\n');
            AccessibilityNodeInfo n = v.createAccessibilityNodeInfo();
            s.append(n.getText()).append('\n').append(n.getContentDescription()).append('\n').append(n.getExtras()).append('\n');
        });
        return s.toString();
    }

    private static TextView find(PracticeActivity a, String label) {
        TextView[] hit = new TextView[1];
        each(a.getWindow().getDecorView(), v -> {
            if (v instanceof TextView && ((TextView) v).getText().toString().equals(label)) hit[0] = (TextView) v;
        });
        return hit[0];
    }

    private static void tap(PracticeActivity a, String label) {
        TextView t = find(a, label);
        assertNotNull(label, t);
        t.performClick();
        idle();
    }

    private JSONObject asked() throws Exception {
        JSONArray recent = new JSONObject(kv.map.get("practice.picker")).getJSONArray("recent");
        return recent.getJSONObject(recent.length() - 1);
    }

    private void assertHidden(String where, String shown, int played) throws Exception {
        String symbol = asked().getString("symbol");
        long time = asked().getLong("time");
        for (String s : RuleConfig.TESTED) assertFalse(where + s, shown.toUpperCase(java.util.Locale.ROOT).contains(Words.base(s)));
        assertFalse(where, Pattern.compile("20[12]\\d[/-]|\\d+/\\d+|\\d+ 月|USDT|" + time).matcher(shown).find());
        // 只比畫面最後一天自己的真實數字；拿別天的比，換算過的價格會碰巧相同（實際看過）
        List<Bar> bars = Make.fixture(symbol, 1000);
        int i = 0;
        while (bars.get(i).openTime != time + played * RuleConfig.DAY_MS) i++;
        MidTerm.Reading r = MidTerm.read(bars.subList(0, i + 1));
        Set<String> real = new HashSet<>();
        for (double v : new double[] {r.close, r.sma200, r.high20, r.low20}) {
            real.add(Words.price(v));
            real.add(Double.toString(v));
        }
        Matcher m = Pattern.compile("[\\d,]*\\d(\\.\\d+)?").matcher(shown);
        while (m.find()) {
            // 位數太少的（天數、0.5%）本來就會碰巧相同
            if (m.group().replaceAll("[.,]", "").length() >= 4) assertFalse(where + m.group(), real.contains(m.group()));
        }
    }

    @Test
    public void nothingLeaksBeforeTheReveal() throws Exception {
        fill();
        String[] answers = {"做多", "做空", "不開"};
        int played = 0;
        Set<Boolean> signals = new HashSet<>();
        for (int seed = 0; seed < 24; seed++) {
            use(seed);
            ShadowLog.clear();
            ActivityController<PracticeActivity> c = open();
            PracticeActivity a = c.get();
            assertHidden("題目 ", text(a), 0);
            assertTrue(text(a).contains("200 日均線"));
            tap(a, answers[seed % 3]);
            int day = 0;
            while (find(a, "下一天") != null) {
                assertHidden("播放 ", text(a), day++);
                Bundle state = new Bundle();
                c.saveInstanceState(state);
                android.os.Parcel p = android.os.Parcel.obtain();
                p.writeBundle(state);
                String raw = new String(p.marshall(), java.nio.charset.StandardCharsets.UTF_16LE);
                p.recycle();
                assertFalse("存檔", raw.contains(asked().getString("symbol")));
                played++;
                tap(a, "下一天");
            }
            for (ShadowLog.LogItem i : ShadowLog.getLogs()) assertFalse(i.msg, String.valueOf(i.msg).contains(asked().getString("symbol")));
            String shown = text(a);
            assertTrue(shown, shown.contains("揭曉：" + Words.base(asked().getString("symbol"))));
            assertTrue(shown.contains("出題日 " + PracticeWords.date(asked().getLong("time"))));
            signals.add(shown.contains("規則是不開"));
            c.pause().stop().destroy();
        }
        assertTrue("要真的播放過", played > 50);
        assertEquals("訊號題和非訊號題都要試到", 2, signals.size());
    }

    @Test
    public void rotationKeepsTheSessionAndCountsOnce() {
        fill();
        ActivityController<PracticeActivity> c = open();
        String question = text(c.get());
        c.recreate();
        idle();
        assertEquals(question, text(c.get()));
        tap(c.get(), "做多");
        String answered = text(c.get());
        c.recreate();
        idle();
        assertEquals(answered, text(c.get()));
        assertEquals(1, PracticeWords.answered(new Score(kv)));
        c.pause().stop().destroy();

        // 行程被關掉再開：重新出題，不會再算一次
        open();
        assertEquals(1, PracticeWords.answered(new Score(kv)));
    }

    @Test
    public void newDataDoesNotRestartTheQuestion() {
        fill();
        PracticeActivity a = open().get();
        View chart = a.content.getChildAt(2);
        String before = text(a);
        for (Runnable r : Updates.LISTENERS) r.run();
        idle();
        assertEquals(before, text(a));
        assertSame("連重組都不要", chart, a.content.getChildAt(2));
    }

    /** 找一題播得夠久的。 */
    private ActivityController<PracticeActivity> longPlay() {
        for (int seed = 0; seed < 60; seed++) {
            use(seed);
            ActivityController<PracticeActivity> c = open();
            tap(c.get(), "不開");
            for (int i = 0; i < 5 && find(c.get(), "下一天") != null; i++) tap(c.get(), "下一天");
            if (find(c.get(), "下一天") != null) return c;
            c.pause().stop().destroy();
        }
        throw new AssertionError("沒有夠長的題目");
    }

    @Test
    public void autoPlayStepsAndPauses() {
        fill();
        ActivityController<PracticeActivity> c = longPlay();
        PracticeActivity a = c.get();
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(5));
        assertTrue("沒按播放就不會動", text(a).contains("第 5 天："));
        tap(a, "播放");
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(620));
        assertTrue(text(a), text(a).contains("第 6 天：") || text(a).contains("揭曉："));
        if (find(a, "暫停") == null) return;
        c.pause().stop();
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(5));
        assertTrue("離開畫面就停", text(a).contains("第 6 天："));
        assertNotNull(find(a, "播放"));
    }

    @Test
    public void resetNeedsConfirmation() {
        fill();
        PracticeActivity a = open().get();
        tap(a, "不開");
        if (find(a, "直接看結果") != null) tap(a, "直接看結果");
        tap(a, "清除統計");
        AlertDialog d = ShadowAlertDialog.getLatestAlertDialog();
        d.getButton(DialogInterface.BUTTON_NEGATIVE).performClick();
        idle();
        assertEquals(1, PracticeWords.answered(new Score(kv)));
        tap(a, "清除統計");
        ShadowAlertDialog.getLatestAlertDialog().getButton(DialogInterface.BUTTON_POSITIVE).performClick();
        idle();
        assertEquals(0, PracticeWords.answered(new Score(kv)));
        assertNull(find(a, "清除統計"));
        tap(a, "下一題");
        ready(a);
        assertNotNull(find(a, "做空"));
    }

    @Test
    public void noDataOffersUpdateThenAsksByItself() {
        PracticeActivity a = open().get();
        assertTrue(text(a).contains("日線夠長的有 0 個"));
        assertNotNull(find(a, "↻ 更新資料"));
        fill();
        for (Runnable r : Updates.LISTENERS) r.run();
        for (int i = 0; i < 500 && find(a, "做多") == null; i++) {
            android.os.SystemClock.sleep(1);
            try {
                Thread.sleep(10);
            } catch (InterruptedException e) {
                throw new AssertionError(e);
            }
            idle();
        }
        assertNotNull(find(a, "做多"));
    }

    @Test
    public void fullStorageIsExplained() {
        fill();
        PracticeActivity a = open().get();
        kv.full = true;
        tap(a, "不開");
        if (find(a, "直接看結果") != null) tap(a, "直接看結果");
        assertTrue(text(a).contains("這題沒有計入統計"));
        tap(a, "下一題");
        ready(a);
        assertTrue(text(a).contains("沒辦法出題"));
        kv.full = false;
        tap(a, "再試一次");
        ready(a);
        assertNotNull(find(a, "做多"));
    }

    // ---- 截圖 ----

    @Test
    public void looks() {
        fill();
        lookSeed = findLookSeed();
        for (boolean night : new boolean[] {false, true}) {
            for (float scale : new float[] {1f, 2f}) {
                String tail = (night ? "-night-" : "-day-") + (int) scale;
                kv.map.clear();
                shot("practice-nodata" + tail, night, scale, a -> { });
                fill();
                shot("practice-question" + tail, night, scale, a -> { });
                shot("practice-play" + tail, night, scale, a -> {
                    tap(a, "不開");
                    for (int i = 0; i < 25; i++) tap(a, "下一天");
                    assertNotNull("截圖要停在播放中", find(a, "下一天"));
                });
                shot("practice-reveal" + tail, night, scale, a -> {
                    tap(a, "不開");
                    tap(a, "直接看結果");
                });
            }
        }
    }

    private void shot(String name, boolean night, float scale, Consumer<PracticeActivity> then) {
        kv.map.remove("practice.picker");
        kv.map.remove("practice.score");
        use(lookSeed);
        Shots s = Shots.activity(name, PracticeActivity.class, new Intent(), 360, 740, night, scale, a -> {
            ready(a);
            then.accept(a);
        });
        assertEquals(name, List.of(), s.problems);
        List<String> small = new ArrayList<>();
        each(s.root, v -> {
            if (v.isClickable() && v.getHeight() < 96) small.add(v.toString());
        });
        assertEquals("至少 48dp", List.of(), small);
    }

    /** 第一題是訊號題，而且持倉超過 25 天。 */
    private long lookSeed;

    private long findLookSeed() {
        for (long seed = 0; seed < 200; seed++) {
            kv.map.remove("practice.picker");
            use(seed);
            ActivityController<PracticeActivity> c = open();
            tap(c.get(), "不開");
            for (int i = 0; i < 26 && find(c.get(), "下一天") != null; i++) tap(c.get(), "下一天");
            boolean found = find(c.get(), "下一天") != null;
            c.pause().stop().destroy();
            if (found) return seed;
        }
        throw new AssertionError("沒有夠長的題目");
    }
}
