package tw.tradegate;

import static org.junit.Assert.*;

import android.app.Activity;
import android.content.Intent;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.android.controller.ActivityController;

import tw.tradegate.core.watch.Watchlist;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** 每一頁真的打開、操作，並畫成圖檢查截字。 */
@RunWith(RobolectricTestRunner.class)
public class PagesTest {
    private FakeMarket m;

    @Before public void setUp() {
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("Asia/Taipei"));
        m = new FakeMarket();
    }

    /** 等背景工作都做完、畫面也畫好。 */
    static void settle() {
        try {
            for (int i = 0; i < 6; i++) {
                Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(300));
                Io.NET.submit(() -> { }).get();
                Io.STORE.submit(() -> { }).get();
            }
        } catch (Exception e) {
            throw new AssertionError(e);
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle();
    }

    static List<TextView> texts(View v) {
        List<TextView> out = new ArrayList<>();
        if (v.getVisibility() != View.VISIBLE) return out;
        if (v instanceof TextView) out.add((TextView) v);
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) out.addAll(texts(((ViewGroup) v).getChildAt(i)));
        return out;
    }

    static String all(Activity a) {
        StringBuilder b = new StringBuilder();
        for (TextView t : texts(a.getWindow().getDecorView())) b.append(t.getText()).append('\n');
        return b.toString();
    }

    static TextView find(Activity a, String label) {
        for (TextView t : texts(a.getWindow().getDecorView())) {
            if (label.contentEquals(t.getText()) || label.contentEquals(String.valueOf(t.getContentDescription()))) return t;
        }
        throw new AssertionError("沒有「" + label + "」\n" + all(a));
    }

    static void tap(Activity a, String label) {
        TextView t = find(a, label);
        assertTrue(label, t.isEnabled());
        t.performClick();
        settle();
    }

    static List<EditText> edits(Activity a) {
        List<EditText> out = new ArrayList<>();
        for (TextView t : texts(a.getWindow().getDecorView())) if (t instanceof EditText) out.add((EditText) t);
        return out;
    }

    private static Intent judge(String s) {
        return JudgeActivity.intent(RuntimeEnvironment.getApplication(), s);
    }

    // ---- 總覽 ----

    @Test public void widgetSymbolOpensOnlyWatchedCoins() {
        m.refresh();
        for (String s : new String[] {"SOLUSDT", "EVILUSDT", ""}) {
            try (ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class,
                    new Intent().putExtra(MainActivity.EXTRA_SYMBOL, s)).setup()) {
                settle();
                Intent next = Shadows.shadowOf(c.get()).getNextStartedActivity();
                if (!s.equals("SOLUSDT")) {
                    assertNull(s, next);
                    // 已經開著時從小工具點另一個幣
                    c.newIntent(new Intent().putExtra(MainActivity.EXTRA_SYMBOL, "BTCUSDT"));
                    settle();
                    next = Shadows.shadowOf(c.get()).getNextStartedActivity();
                    assertEquals("BTCUSDT", next.getStringExtra("symbol"));
                } else {
                    assertEquals(JudgeActivity.class.getName(), next.getComponent().getClassName());
                    assertEquals(s, next.getStringExtra("symbol"));
                }
            }
        }
    }

    /** 分頁裡再點進去的頁：有返回鈕，亮的是它所屬的分頁，而且不只靠顏色。 */
    @Test public void innerPagesShowTheWayBack() {
        m.refresh();
        for (Object[] x : new Object[][] {{judge("BTCUSDT"), JudgeActivity.class, "判斷"},
                {new Intent(), TradeActivity.class, "帳本"}, {new Intent(), TransferActivity.class, "帳本"}}) {
            try (ActivityController<? extends Activity> c = Robolectric.buildActivity((Class<? extends Activity>) x[1], (Intent) x[0]).setup()) {
                settle();
                for (String tab : new String[] {"判斷", "幣種", "練習", "帳本", "說明"}) {
                    TextView t = find(c.get(), tab);
                    assertEquals(tab, tab.equals(x[2]), t.isSelected());
                    assertEquals(tab, tab.equals(x[2]), t.getTypeface().isBold());
                }
                tap(c.get(), "返回");
                assertTrue(c.get().isFinishing());
            }
        }
        try (ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class).setup()) {
            settle();
            assertFalse("分頁本身沒有上一頁", all(c.get()).contains("返回"));
            assertTrue(find(c.get(), "判斷").isSelected());
        }
    }

    // ---- 判斷 ----

    @Test public void typingRecomputesAndKeepsTheField() {
        m.trend.put("SOLUSDT", 1);
        m.refresh();
        try (ActivityController<JudgeActivity> c = Robolectric.buildActivity(JudgeActivity.class, judge("SOLUSDT")).setup()) {
            settle();
            JudgeActivity a = c.get();
            assertTrue(all(a), all(a).contains("還沒填總資金"));
            EditText equity = edits(a).get(0);
            assertEquals("0.5", edits(a).get(1).getText().toString());
            equity.requestFocus();
            equity.setText("１０，０００");
            equity.setSelection(3);
            settle();
            assertEquals(10_000, m.app.settings.equity(), 0);
            assertTrue(all(a), all(a).contains("碰到止損約虧"));
            assertSame("同一個欄位，沒有重建", equity, edits(a).get(0));
            assertTrue(equity.hasFocus());
            assertEquals("１０，０００", equity.getText().toString());
            assertEquals(3, equity.getSelectionStart());

            // 背景更新完重畫，也不能動到打到一半的字
            equity.setText("1,5");
            settle();
            Updates.redraw(a);
            settle();
            assertEquals("1,5", equity.getText().toString());
            assertTrue(all(a), all(a).contains("千分位") && all(a).contains("欄位有錯"));
            assertFalse(all(a).contains("碰到止損約虧"));
            assertEquals("錯的不存", 10_000, m.app.settings.equity(), 0);

            c.recreate();
            settle();
            assertEquals("轉向後還在", "1,5", edits(c.get()).get(0).getText().toString());
            edits(c.get()).get(0).setText("");
            settle();
            assertNull(m.app.settings.equity());
        }
    }

    @Test public void lastKeystrokeIsSavedWhenLeaving() {
        m.refresh();
        try (ActivityController<JudgeActivity> c = Robolectric.buildActivity(JudgeActivity.class, judge("SOLUSDT")).setup()) {
            settle();
            edits(c.get()).get(1).setText("0.7");
            c.pause().stop();
            settle();
            assertEquals(0.007, m.app.settings.risk(), 0);
        }
    }

    @Test public void reminderAndRealityAreAlwaysThere() {
        try (ActivityController<JudgeActivity> c = Robolectric.buildActivity(JudgeActivity.class, judge("BTCUSDT")).setup()) {
            settle();
            String s = all(c.get());
            assertTrue(s, s.contains(JudgeText.STOP_REMINDER) && s.contains(JudgeText.REALITY));
            assertTrue(s, s.contains("中期") && s.contains("短期") && s.contains("長期"));
        }
    }

    /** 填好就收成一行，下單數字才看得到；有錯就不能收。 */
    @Test public void filledNumbersFoldIntoOneLine() {
        m.trend.put("SOLUSDT", 1);
        m.app.settings.setEquity(10_000.0);
        m.refresh();
        try (ActivityController<JudgeActivity> c = Robolectric.buildActivity(JudgeActivity.class, judge("SOLUSDT")).setup()) {
            settle();
            JudgeActivity a = c.get();
            assertEquals(0, edits(a).size());
            assertTrue(all(a), all(a).contains("總資金 10000 USDT・風險 0.5%・盈虧比 2"));
            assertTrue(all(a), all(a).contains(JudgeText.REALITY) && all(a).contains(JudgeText.STOP_REMINDER));
            tap(a, "修改");
            edits(a).get(0).setText("1,5");
            settle();
            assertFalse("填錯時不能收起", texts(a.getWindow().getDecorView()).stream().anyMatch(t -> "收起".contentEquals(t.getText())));
            edits(a).get(0).setText("20000");
            settle();
            tap(a, "收起");
            assertTrue(all(a), all(a).contains("總資金 20000 USDT"));
        }
    }

    /** 從分頁點進來的頁要有返回，下面的分頁也要亮在它的上一層。 */
    @Test public void innerPagesHaveBackAndKeepTheirTabLit() {
        try (ActivityController<JudgeActivity> c = Robolectric.buildActivity(JudgeActivity.class, judge("SOLUSDT")).setup()) {
            settle();
            JudgeActivity a = c.get();
            assertTrue(find(a, "判斷").isSelected());
            assertFalse(find(a, "帳本").isSelected());
            ArrayList<View> back = new ArrayList<>();
            a.getWindow().getDecorView().findViewsWithText(back, "返回", View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
            assertEquals(1, back.size());
            back.get(0).performClick();
            assertTrue(a.isFinishing());
        }
    }

    @Test public void fullStorageIsReported() {
        m.refresh();
        try (ActivityController<JudgeActivity> c = Robolectric.buildActivity(JudgeActivity.class, judge("SOLUSDT")).setup()) {
            settle();
            m.kv.full = true;
            edits(c.get()).get(0).setText("500");
            settle();
            assertTrue(all(c.get()).contains(Io.SAVE_FAILED));
        }
    }

    // ---- 幣種 ----

    @Test public void searchAddDeleteUndoAcrossRotation() {
        m.refresh();
        try (ActivityController<CoinsActivity> c = Robolectric.buildActivity(CoinsActivity.class).setup()) {
            settle();
            edits(c.get()).get(0).setText("pepe");
            c.recreate();
            settle();
            assertEquals("pepe", edits(c.get()).get(0).getText().toString());
            tap(c.get(), "加入 PEPE");
            assertTrue(all(c.get()), all(c.get()).contains("成交額偏低"));
            assertEquals("還沒確認不能先加", 8, m.app.watchlist().symbols().size());
            tap(c.get(), "知道了，加入 PEPE");
            assertEquals("PEPEUSDT", m.app.watchlist().symbols().get(8));
            assertTrue(all(c.get()), all(c.get()).contains("排在第 9"));

            act(c.get(), "ETH", R.id.move_up);
            assertEquals("ETHUSDT", m.app.watchlist().symbols().get(0));
            assertFalse("已經最上面，不能再上移", actions(card(c.get(), "ETH")).contains(R.id.move_up));
            act(c.get(), "ETH", R.id.move_down);
            act(c.get(), "ETH", R.id.move_up);

            tap(c.get(), "刪除 SOL");
            assertFalse(m.app.watchlist().symbols().contains("SOLUSDT"));
            c.recreate();
            settle();
            tap(c.get(), "復原 SOL");
            assertEquals("回到原本的位置", 2, m.app.watchlist().symbols().indexOf("SOLUSDT"));
        }
    }

    @Test public void draggingTheHandleReorders() {
        m.refresh();
        try (ActivityController<CoinsActivity> c = Robolectric.buildActivity(CoinsActivity.class).setup()) {
            settle();
            CoinsActivity a = c.get();
            ViewGroup card = card(a, "BTC");
            View grip = card.getChildAt(card.getChildCount() - 1);
            View row = (View) card.getParent();
            assertTrue("要有排版才算數", row.getHeight() > 0);
            float to = row.getHeight() * 2.2f;
            touch(grip, android.view.MotionEvent.ACTION_DOWN, 0);
            touch(grip, android.view.MotionEvent.ACTION_MOVE, to);
            // 拖到一半有新資料：不能重畫把手裡那列弄丟
            Updates.redraw(a);
            Shadows.shadowOf(Looper.getMainLooper()).runOneTask();
            assertSame(row, card.getParent());
            assertNotNull(row.getParent());
            touch(grip, android.view.MotionEvent.ACTION_UP, to);
            settle();
            assertEquals(List.of("ETHUSDT", "SOLUSDT", "BTCUSDT"), m.app.watchlist().symbols().subList(0, 3));
            assertTrue(card(a, "BTC").getContentDescription().toString().startsWith("BTC，排第 3"));
        }
    }

    @Test public void holdingARowReordersButSwipingDoesNot() {
        m.refresh();
        try (ActivityController<CoinsActivity> c = Robolectric.buildActivity(CoinsActivity.class).setup()) {
            settle();
            CoinsActivity a = c.get();
            List<String> before = m.app.watchlist().symbols();
            View card = card(a, "BTC");
            float to = ((View) card.getParent()).getHeight() * 2.2f;
            // 一碰就滑：是要捲動
            touch(card, android.view.MotionEvent.ACTION_DOWN, 0);
            touch(card, android.view.MotionEvent.ACTION_MOVE, to);
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1));
            touch(card, android.view.MotionEvent.ACTION_UP, to);
            settle();
            assertEquals(before, m.app.watchlist().symbols());
            // 按住再拖
            card = card(a, "BTC");
            touch(card, android.view.MotionEvent.ACTION_DOWN, 0);
            // 拖曳中每一格都會排下一格，不能跑到沒事為止
            org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(1));
            View row = (View) card.getParent();
            // Android 8 前面會多排一件系統的工作
            for (int i = 0; i < 5 && row.getElevation() == 0; i++) Shadows.shadowOf(Looper.getMainLooper()).runOneTask();
            assertTrue("按住要提起來", row.getElevation() > 0);
            touch(card, android.view.MotionEvent.ACTION_MOVE, to);
            touch(card, android.view.MotionEvent.ACTION_UP, to);
            settle();
            assertEquals(List.of("ETHUSDT", "SOLUSDT", "BTCUSDT"), m.app.watchlist().symbols().subList(0, 3));
        }
    }

    /** 幣種頁的那一列。 */
    private static ViewGroup card(View v, String base) {
        CharSequence d = v.getContentDescription();
        if (v instanceof ViewGroup && d != null && d.toString().startsWith(base + "，排第")) return (ViewGroup) v;
        if (v instanceof ViewGroup) {
            for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) {
                ViewGroup found = card(((ViewGroup) v).getChildAt(i), base);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static ViewGroup card(Activity a, String base) {
        return card(a.getWindow().getDecorView(), base);
    }

    private static List<Integer> actions(View v) {
        List<Integer> out = new ArrayList<>();
        for (android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction x : v.createAccessibilityNodeInfo().getActionList()) out.add(x.getId());
        return out;
    }

    private static void act(Activity a, String base, int action) {
        View v = card(a, base);
        assertTrue(actions(v).contains(action));
        assertTrue(v.performAccessibilityAction(action, null));
        settle();
    }

    private static void touch(View v, int action, float dy) {
        android.view.MotionEvent e = android.view.MotionEvent.obtain(0, 0, action, 10, 10 + dy, 0);
        v.dispatchTouchEvent(e);
        e.recycle();
    }

    @Test public void offlineAndBrokenListAreExplained() {
        m.offline = true;
        m.kv.put("watchlist", "[\"SOLUSDT\",5]");
        try (ActivityController<CoinsActivity> c = Robolectric.buildActivity(CoinsActivity.class).setup()) {
            settle();
            String s = all(c.get());
            assertTrue(s, s.contains("要連上網路才能新增") && s.contains(CoinsText.BROKEN));
            m.offline = false;
            tap(c.get(), "重試");
            assertTrue(all(c.get()).contains("輸入代號或名稱"));
            tap(c.get(), "知道了，用現在這份");
            assertFalse(new Watchlist(m.kv).broken());
            assertFalse(all(c.get()).contains(CoinsText.BROKEN));
        }
    }

    // ---- 截圖 ----

    private <A extends Activity> void shoot(String name, Class<A> type, Intent intent, Consumer<A> prepare) {
        List<String> problems = new ArrayList<>();
        for (boolean night : new boolean[] {false, true}) {
            for (float scale : new float[] {1f, 2f}) {
                for (int width : new int[] {320, 411}) {
                    if (width == 411 && night) continue;
                    Shots s = Shots.activity(name + (night ? "-night" : "-day") + "-" + (int) scale + "x-" + width, type, intent,
                            width, 640, night, scale, a -> {
                                settle();
                                if (prepare != null) prepare.accept(a);
                                settle();
                                assertTargets(a);
                            });
                    for (String p : s.problems) problems.add(s.png.getName() + " " + p);
                }
            }
        }
        assertEquals(String.join("\n", problems), 0, problems.size());
    }

    /** 每個可以點的東西至少 48dp 高，而且有名字。 */
    private static void assertTargets(Activity a) {
        for (TextView t : texts(a.getWindow().getDecorView())) {
            if (!t.isClickable()) continue;
            assertTrue(t.getText() + " " + t.getMinHeight(), t.getMinHeight() >= Ui.dp(a, 48));
            assertTrue(t.length() > 0 || t.getHint() != null);
        }
    }

    private void busyDay() {
        m.trend.put("BTCUSDT", -1);
        m.trend.put("SOLUSDT", 1);
        m.trend.put("DOGEUSDT", 1);
        m.trend.put("XRPUSDT", -1);
        m.delisted.add("SUIUSDT");
        m.app.settings.setEquity(10_000.0);
        m.kv.put("watchlist", "[\"BTCUSDT\",\"ETHUSDT\",\"SOLUSDT\",\"SUIUSDT\",\"DOGEUSDT\",\"XRPUSDT\",\"PENGUUSDT\"]");
        m.history.put("PENGUUSDT", 120);
        m.refresh();
    }

    @Test public void shootMain() {
        busyDay();
        shoot("main", MainActivity.class, new Intent(), null);
    }

    @Test public void shootJudgeFutures() {
        busyDay();
        shoot("judge-btc", JudgeActivity.class, judge("BTCUSDT"), null);
    }

    @Test public void shootJudgeSpot() {
        busyDay();
        shoot("judge-sol", JudgeActivity.class, judge("SOLUSDT"), null);
    }

    @Test public void shootJudgeErrors() {
        busyDay();
        shoot("judge-pengu-error", JudgeActivity.class, judge("PENGUUSDT"), a -> {
            if (edits(a).isEmpty()) tap(a, "修改"); // 第一次是收起來的，之後記得錯的值
            edits(a).get(0).setText("1,5");
            edits(a).get(1).setText("3");
            edits(a).get(2).setText("9");
        });
    }

    @Test public void shootJudgeInsufficient() {
        busyDay();
        m.app.settings.setEquity(300.0);
        shoot("judge-btc-300", JudgeActivity.class, judge("BTCUSDT"), null);
    }

    @Test public void shootCoins() {
        busyDay();
        shoot("coins", CoinsActivity.class, new Intent(), a -> {
            m.kv.put("watchlist", "[\"BTCUSDT\",\"ETHUSDT\",\"SOLUSDT\",\"SUIUSDT\",\"DOGEUSDT\",\"XRPUSDT\",\"PENGUUSDT\"]");
            Updates.redraw(a);
            settle();
            edits(a).get(0).setText("p");
            settle();
            tap(a, "加入 PEPE");
            tap(a, "刪除 DOGE");
        });
    }

    @Test public void shootCoinsOfflineAndBroken() {
        m.offline = true;
        m.kv.put("watchlist", "[\"SOLUSDT\",5]");
        shoot("coins-offline", CoinsActivity.class, new Intent(), a -> edits(a).get(0).setText("sol"));
    }

    @Test public void shootHelp() {
        shoot("help", HelpActivity.class, new Intent(), null);
    }
}
