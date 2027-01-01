package tw.tradegate;

import static org.junit.Assert.*;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;

import org.json.JSONArray;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.android.controller.ActivityController;

import tw.tradegate.core.Keep;
import tw.tradegate.core.Fakes;
import tw.tradegate.core.Http;
import tw.tradegate.core.board.Board;
import tw.tradegate.core.board.Plan;
import tw.tradegate.core.data.CoinStore;
import tw.tradegate.core.data.FakeBinance;
import tw.tradegate.core.data.Refresher;
import tw.tradegate.core.ledger.Hedge;
import tw.tradegate.core.ledger.HedgeRequest;
import tw.tradegate.core.ledger.Ledger;
import tw.tradegate.core.ledger.OpenRequest;
import tw.tradegate.core.ledger.Trade;
import tw.tradegate.core.ledger.TradeForm;
import tw.tradegate.core.ledger.Violation;
import tw.tradegate.rules.Direction;
import tw.tradegate.rules.DrawdownLines;
import tw.tradegate.rules.Gate;
import tw.tradegate.rules.Strategy;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.BooleanSupplier;

/** 帳本頁：畫出來看有沒有截字，並真的按過一輪。圖在 app/build/shots。 */
@RunWith(RobolectricTestRunner.class)
public class LedgerPagesTest {
    static final long NOW = Instant.parse("2026-12-30T00:02:00Z").toEpochMilli(), DAY = FakeBinance.DAY;
    static final long LAST = Math.floorDiv(NOW, DAY) * DAY - DAY;

    final Fakes.MemoryKv kv = new Fakes.MemoryKv();
    final Fakes.FakeClock clock = new Fakes.FakeClock();
    App app;

    @Before
    public void setUp() {
        clock.now = NOW;
        FakeBinance fake = new FakeBinance(clock);
        fake.prices.put("SOLUSDT", "103");
        // SOL 緩漲、最後一天突破；其他是平的
        Http http = url -> {
            Http.Response r = fake.get(url);
            if (r.code == 200 && spike > 0 && url.contains("/klines") && url.contains("BTCUSDT") && url.contains("interval=4h")) {
                try {
                    JSONArray b = new JSONArray(r.body);
                    for (int i = 0; i < b.length(); i++) if (b.getJSONArray(i).getLong(0) == BAR) b.getJSONArray(i).put(2, String.valueOf(spike));
                    r = new Http.Response(200, b.toString());
                } catch (org.json.JSONException e) {
                    throw new AssertionError(e);
                }
            }
            if (r.code != 200 || !url.contains("/klines") || !url.contains("SOLUSDT")) return r;
            try {
                JSONArray a = new JSONArray(r.body);
                for (int i = 0; i < a.length(); i++) {
                    JSONArray k = a.getJSONArray(i);
                    long open = k.getLong(0);
                    double c = 100 * Math.pow(1.001, (open - LAST) / (double) DAY) * (open >= LAST ? 1.03 : 1);
                    k.put(1, "" + c).put(2, "" + c * 1.001).put(3, "" + c * 0.999).put(4, "" + c);
                }
                return new Http.Response(200, a.toString());
            } catch (org.json.JSONException e) {
                throw new AssertionError(e);
            }
        };
        net = http;
        app = new App(kv, clock, http, null, 1);
        App.replace(app);
        app.settings.setEquity(10_000.0);
        new Refresher(app.store, app.calendar, http, clock).refresh(app.watchlist().symbols(), NOW + 300_000, new CoinStore.Run());
    }

    @After
    public void tearDown() {
        App.replace(null);
    }

    private static OpenRequest request(String symbol, long at) {
        OpenRequest q = new OpenRequest();
        q.symbol = symbol;
        q.strategy = Strategy.MID;
        q.direction = Direction.LONG;
        q.entry = new BigDecimal("98.5");
        q.stop = new BigDecimal("90.25");
        q.qty = new BigDecimal("5");
        q.equity = new BigDecimal("10000");
        q.risk = 0.005;
        q.rewardRisk = 3.0;
        q.gate = Gate.Decision.OPEN;
        q.openedAt = at;
        return q;
    }

    private Trade closed(String symbol, long at, String exit) {
        Ledger l = app.ledger();
        Trade t = l.open(request(symbol, at));
        return l.close(t.id, new BigDecimal(exit), at + DAY / 2, Trade.ExitReason.STOP_HIT);
    }

    private void holdings() {
        closed("AVAXUSDT", NOW - 40 * DAY, "120");
        Trade t = closed("PEPEUSDT", NOW - 30 * DAY, "90"); // 已經不在觀察清單
        app.ledger().setNote(t.id, "開盤前就掛好止損，照規則出場。");
        app.ledger().open(request("SOLUSDT", NOW - 2 * DAY));
        OpenRequest q = request("BTCUSDT", NOW - 3 * DAY);
        q.strategy = Strategy.LONG_TERM;
        q.stop = null;
        q.qty = new BigDecimal("12.5");
        app.ledger().open(q);
        q = request("ETHUSDT", NOW - DAY);
        q.gate = Gate.Decision.NO_OPEN;
        q.rewardRisk = 8.0;
        app.ledger().open(q);
    }

    private void halt() {
        for (int i = 0; i < 20; i++) closed("XRPUSDT", NOW - (60 - i) * DAY, "90");
    }

    // ---- 等背景讀完 ----

    private static void until(BooleanSupplier ok) {
        long end = System.nanoTime() + 20_000_000_000L;
        while (true) {
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            if (ok.getAsBoolean()) return;
            assertTrue("等太久", System.nanoTime() < end);
            try {
                Thread.sleep(10);
            } catch (InterruptedException e) {
                throw new AssertionError(e);
            }
        }
    }

    private static List<TextView> texts(View v, List<TextView> out) {
        if (v instanceof TextView) out.add((TextView) v);
        else if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) texts(((ViewGroup) v).getChildAt(i), out);
        return out;
    }

    private static TextView find(Activity a, String text) {
        for (TextView t : texts(a.getWindow().getDecorView(), new ArrayList<>())) if (t.getText().toString().contains(text)) return t;
        return null;
    }

    private static void waitFor(Activity a, String text) {
        until(() -> find(a, text) != null);
    }

    private static void tap(Activity a, String text) {
        waitFor(a, text);
        find(a, text).performClick();
    }

    private static EditText field(Activity a, String label) {
        for (TextView t : texts(a.getWindow().getDecorView(), new ArrayList<>())) {
            if (t instanceof EditText && label.contentEquals(t.getContentDescription())) return (EditText) t;
        }
        throw new AssertionError(label);
    }

    private static <A extends Activity> void shots(String name, Class<A> type, Intent intent, String ready, java.util.function.Consumer<A> more) {
        List<String> problems = new ArrayList<>();
        for (float scale : new float[] {1f, 2f}) {
            for (boolean night : new boolean[] {false, true}) {
                Shots s = Shots.activity(name + (night ? "-night" : "-day") + "-" + (int) scale, type, intent, 360, 760, night, scale, a -> {
                    waitFor(a, ready);
                    if (more != null) more.accept(a);
                });
                for (String p : s.problems) problems.add(s.png.getName() + " " + p);
                for (TextView t : texts(s.root, new ArrayList<>())) {
                    if (t.isClickable() && t.getHeight() < 96) problems.add("按鈕不到 48dp：" + t.getText());
                }
            }
        }
        assertEquals(List.of(), problems);
    }

    private static Context context() {
        return RuntimeEnvironment.getApplication();
    }

    // ---- 截圖 ----

    @Test
    public void emptyLedger() {
        shots("ledger-empty", LedgerActivity.class, null, "還沒有單", null);
    }

    @Test
    public void ledgerWithHoldings() {
        holdings();
        shots("ledger-holdings", LedgerActivity.class, null, "今天把止損移到", a -> {
            assertNotNull(find(a, "PEPE"));
            assertNotNull(find(a, "違規：盈虧比高於 5"));
            assertNotNull(find(a, "前沒移，會記成違規"));
        });
    }

    @Test
    public void ledgerAtHalt() {
        halt();
        shots("ledger-halt", LedgerActivity.class, null, "中期停手", null);
    }

    @Test
    public void ledgerAfterBrokenStorage() {
        kv.put("ledger", "garbage");
        shots("ledger-broken", LedgerActivity.class, null, "帳本存檔壞掉了", null);
        shots("transfer-broken", TransferActivity.class, null, "匯出第 1 份原文", null);
    }

    @Test
    public void newTradeFromPlan() {
        shots("trade-plan", TradeActivity.class, TradeActivity.newTrade(context(), "SOLUSDT", Strategy.MID), "照這些數字算：", null);
    }

    @Test
    public void newTradeWithViolationAndErrors() {
        shots("trade-manual", TradeActivity.class, new Intent(), "選一個", a -> {
            field(a, "數量").setText("0,5");
            tap(a, "記下來");
            waitFor(a, "上面有欄位要改");
        });
        shots("trade-violation", TradeActivity.class, TradeActivity.newTrade(context(), "XRPUSDT", Strategy.MID), "進場價", a -> {
            field(a, "進場價（USDT）").setText("100");
            field(a, "止損價（USDT）").setText("95");
            field(a, "數量").setText("20");
            tap(a, "記下來");
            waitFor(a, "這筆會記成違規");
        });
        assertTrue("只是看，還沒存", app.ledger().trades().isEmpty());
    }

    @Test
    public void moveCloseAndNotePages() {
        holdings();
        String sol = app.ledger().holdings().get(0).id;
        shots("trade-move", TradeActivity.class, TradeActivity.on(context(), TradeActivity.MOVE, sol), "新的止損價", null);
        shots("trade-close", TradeActivity.class, TradeActivity.on(context(), TradeActivity.CLOSE, sol), "出場價", a -> {
            field(a, "出場價（USDT）").setText("120");
            tap(a, "看結果");
            waitFor(a, "確定出場");
        });
        shots("trade-note", TradeActivity.class, TradeActivity.on(context(), TradeActivity.NOTE, sol), "記下來", null);
    }

    // ---- 自己長抱（docs/hold.md） ----

    /** 平的走勢，長期目標是 0%：原本會叫人賣。走一遍改成自己長抱，再看首頁、判斷、帳本都不再叫。 */
    @Test
    public void ownHoldingFromTheLedger() {
        Trade a = spot();
        OpenRequest q = request("BTCUSDT", NOW - 2 * DAY);
        q.strategy = Strategy.LONG_TERM;
        q.stop = null;
        q.qty = new BigDecimal("1");
        Trade b = app.ledger().open(q);
        shots("ledger-must-sell", LedgerActivity.class, null, "長期目標 0%，要賣出", x -> assertNotNull(find(x, "按「修改」可以改")));
        Intent edit = TradeActivity.on(context(), TradeActivity.NOTE, a.id).putExtra(TradeActivity.KEEPING, true);
        shots("hold-edit", TradeActivity.class, edit, "這筆怎麼抱", x -> assertNotNull(find(x, "修改長期現貨") != null && find(x, "進場 98.5・200 顆・") != null ? x : null));
        app.ledger().describe(a.id, "", Keep.OWN, false);
        shots("ledger-hold-mixed", LedgerActivity.class, null, "自己長抱，不照規則賣", x -> assertNotNull(find(x, "長期目標 0%，照規則的要賣出")));
        shots("main-hold-mixed", MainActivity.class, null, "BTC（自己長抱的除外） 要賣出", null);
        app.ledger().describe(a.id, "", Keep.OWN, true);
        assertTrue(app.ledger().trade(b.id).own);
        shots("ledger-hold", LedgerActivity.class, null, "自己長抱，不照規則賣", x -> {
            assertNull(find(x, "要賣出"));
            assertNull(find(x, "就全部賣出"));
        });
        shots("main-hold", MainActivity.class, null, "自己長抱，不照規則賣", x -> assertNull(find(x, "要賣出")));
        app.ledger().close(b.id, new BigDecimal("50"), NOW, Trade.ExitReason.MANUAL);
        shots("ledger-hold-sold", LedgerActivity.class, null, "另有自己長抱的 1 筆", null);
    }

    /** 一半長抱、一半照規則又有避險：只叫他平掉多出來的；賣完之後看他選的提醒買，新買的預設照規則。 */
    @Test
    public void halfAndHalfIsToldHowMuchToClose() {
        Trade core = spot();
        app.ledger().describe(core.id, "", Keep.OWN_BUY, false);
        OpenRequest q = request("BTCUSDT", NOW - 2 * DAY);
        q.strategy = Strategy.LONG_TERM;
        q.stop = null;
        q.qty = new BigDecimal("100");
        Trade rule = app.ledger().open(q);
        tw.tradegate.core.ledger.HedgeRequest h = new tw.tradegate.core.ledger.HedgeRequest();
        h.symbol = "BTCUSDT";
        h.kind = Hedge.Kind.USDT;
        h.entry = new BigDecimal("100");
        h.size = new BigDecimal("220");
        h.margin = new BigDecimal("15000");
        h.openedAt = NOW - DAY;
        app.ledger().openHedge(h);
        shots("main-half-hedged", MainActivity.class, null, "BTC（先平掉 20 顆 USDT 本位避險；自己長抱的除外） 要賣出", null);
        shots("ledger-half-hedged", LedgerActivity.class, null, "照規則的想賣，要先平掉 20 顆 USDT 本位避險", null);
        shots("trade-close-rule", TradeActivity.class, TradeActivity.on(context(), TradeActivity.CLOSE, rule.id), "照規則的想賣，要先平掉 20 顆 USDT 本位避險", null);
        assertTrue(HedgeText.selling(app.ledger().exposures().get("BTCUSDT"), rule.qty).contains("賣這 100 顆之前，要先平掉 20 顆 USDT 本位避險"));
        assertEquals("沒有多出來的，就什麼都不說", "", HedgeText.selling(app.ledger().exposures().get("BTCUSDT"), new BigDecimal("50")));
        Trade second = app.ledger().open(q);
        shots("trade-close-two", TradeActivity.class, TradeActivity.on(context(), TradeActivity.CLOSE, rule.id), "照規則的想全部賣，要先平掉 20 顆", null);
        app.ledger().close(second.id, new BigDecimal("100"), NOW, Trade.ExitReason.MANUAL);
        app.ledger().close(rule.id, new BigDecimal("100"), NOW, Trade.ExitReason.REBALANCE);
        Board.Row r = app.board().rows.get(0);
        assertEquals(Keep.RULE, TradeForm.from(r, Strategy.LONG_TERM, app.settings).keep());
        assertEquals("自己長抱", JudgeText.longVerdict(r));
        assertTrue(JudgeText.longReasons(r, 30_000.0).toString().contains("低於目標時會說可以買"));
        shots("hold-edit-buy", TradeActivity.class, TradeActivity.on(context(), TradeActivity.NOTE, core.id).putExtra(TradeActivity.KEEPING, true), "自己長抱，可以買時提醒", null);
    }

    /** 點開選單，選第 i 個。 */
    private static void choose(Activity a, String label, int i) {
        ArrayList<View> found = new ArrayList<>();
        a.getWindow().getDecorView().findViewsWithText(found, label + "：", View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
        found.get(0).performClick();
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
        ((android.app.AlertDialog) org.robolectric.shadows.ShadowDialog.getLatestDialog()).getListView().performItemClick(null, i, i);
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
    }

    /** 選了長期再改回中期、短期：以前會當掉。打過的字要還在。 */
    @Test
    public void leavingLongTermKeepsTheForm() {
        try (ActivityController<TradeActivity> c = Robolectric.buildActivity(TradeActivity.class,
                TradeActivity.newTrade(context(), "BTCUSDT", Strategy.LONG_TERM)).setup()) {
            waitFor(c.get(), "這筆怎麼抱");
            field(c.get(), "數量").setText("7");
            choose(c.get(), "策略", 1);
            assertNotNull(find(c.get(), "單筆風險"));
            assertEquals("7", field(c.get(), "數量").getText().toString());
        }
    }

    /** 新買的一律預設照規則；選了就照選的，旋轉也不會不見。 */
    @Test
    public void newLotIsRuleUnlessChosen() {
        Board.Row none = app.board().rows.get(0);
        assertEquals(Keep.RULE, TradeForm.from(none, Strategy.LONG_TERM, app.settings).keep());
        app.ledger().describe(spot().id, "", Keep.OWN, false);
        Board.Row held = app.board().rows.get(0);
        TradeForm f = TradeForm.from(held, Strategy.LONG_TERM, app.settings);
        assertEquals("不跟著手上的猜，不然該賣時不會提醒", Keep.RULE, f.keep());
        assertEquals("不照規則，不幫他算要補多少", "", f.qty);
        f.keep = Keep.OWN_BUY;
        assertEquals(Keep.OWN_BUY, TradeForm.restore(f.save()).keep());
        f.strategy = Strategy.MID;
        f.keep = Keep.OWN;
        assertEquals(Keep.RULE, f.keep());
        shots("trade-long-own", TradeActivity.class, TradeActivity.newTrade(context(), "BTCUSDT", Strategy.LONG_TERM), "照長期規則", x -> {
            assertNotNull(find(x, "會提醒你全部賣出"));
            field(x, "數量").setText("2");
            tap(x, "記下來");
            until(x::isFinishing);
        });
        List<Trade> all = app.ledger().trades();
        assertEquals(Keep.RULE, all.get(all.size() - 1).keep);
    }

    /** 匯入舊備份後同一種避險有兩筆：首頁和帳本都要說，並說怎麼處理。 */
    @Test
    public void duplicateHedgeIsShown() {
        spot();
        Hedge h = hedge(Hedge.Kind.USDT, "50", "5000");
        String backup = app.ledger().exportJson(null);
        app.ledger().deleteHedge(h.id);
        hedge(Hedge.Kind.USDT, "40", "5000");
        app.ledger().importJson(backup);
        shots("ledger-hedge-double", LedgerActivity.class, null, "USDT 本位避險有兩筆", x -> assertNotNull(find(x, "交易所裡，同一個幣")));
        shots("main-hedge-double", MainActivity.class, null, "BTC USDT 本位避險有兩筆", null);
    }

    // ---- 避險（docs/hedge.md） ----

    /** 200 顆長期現貨，現價約 100。 */
    private Trade spot() {
        app.settings.setEquity(30_000.0);
        OpenRequest q = request("BTCUSDT", NOW - 3 * DAY);
        q.strategy = Strategy.LONG_TERM;
        q.stop = null;
        q.qty = new BigDecimal("200");
        q.equity = new BigDecimal("30000");
        return app.ledger().open(q);
    }

    private Hedge hedge(Hedge.Kind kind, String size, String margin) {
        HedgeRequest q = new HedgeRequest();
        q.symbol = "BTCUSDT";
        q.kind = kind;
        q.entry = new BigDecimal("100");
        q.size = new BigDecimal(size);
        q.margin = new BigDecimal(margin);
        q.openedAt = NOW - DAY;
        return app.ledger().openHedge(q);
    }

    @Test
    public void hedgePages() {
        Trade t = spot();
        shots("hedge-new", HedgeActivity.class, HedgeActivity.open(context(), "BTCUSDT"), "開下去會變怎樣", a -> {
            field(a, "進場價（美元）").setText("100");
            tap(a, "避險一半");
            assertEquals("100", field(a, "開幾張空單（一張 100 美元）").getText().toString());
            field(a, "押幾顆幣").setText("20");
            waitFor(a, "這時空單已被強平");
        });
        Hedge h = hedge(Hedge.Kind.COIN, "100", "100");
        hedge(Hedge.Kind.USDT, "20", "500");
        Ledger.HedgeEdit edit = new Ledger.HedgeEdit();
        edit.closeAbove = new BigDecimal("150");
        edit.funding = new BigDecimal("-0.5");
        edit.note = "怕大跌";
        app.ledger().editHedge(h.id, edit);
        shots("ledger-hedge", LedgerActivity.class, null, "等於持有 80 顆", a -> {
            assertNotNull(find(a, "付出 0.5 顆"));
            assertNotNull(find(a, "想賣，要先平避險空單"));
        });
        shots("hedge-edit", HedgeActivity.class, HedgeActivity.edit(context(), h.id), "到目前為止的資金費", null);
        shots("hedge-close", HedgeActivity.class, HedgeActivity.close(context(), h.id), "平倉價", a -> {
            field(a, "平倉價（美元）").setText("80");
            tap(a, "看結果");
            waitFor(a, "長期現貨會從 200 變成");
        });
        shots("hedge-sell-spot", TradeActivity.class, TradeActivity.on(context(), TradeActivity.CLOSE, t.id), "出場價", a -> {
            field(a, "出場價（USDT）").setText("100");
            tap(a, "看結果");
            waitFor(a, "之前，要先平避險空單，不然空單沒有現貨可以抵");
        });
        app.ledger().close(t.id, new BigDecimal("100"), NOW, Trade.ExitReason.MANUAL);
        shots("ledger-naked", LedgerActivity.class, null, "避險空單比現貨多 120 顆", null);
        shots("main-naked", MainActivity.class, null, "BTC 避險空單比現貨多 120 顆", a -> {
            assertNotNull(find(a, "除了避險空單，沒有其他持倉"));
            assertNull(find(a, "目前沒有持倉"));
        });
        app.ledger().closeHedge(h.id, null, new BigDecimal("80"), NOW, false);
        shots("ledger-hedge-past", LedgerActivity.class, null, "已平倉的避險（1）", null);
    }

    /** 只賣一部分，存到一半旋轉畫面再按一次，不能賣兩次。 */
    @Test
    public void partialSaleIsSavedOnceAcrossRotation() {
        spot();
        Trade t = app.ledger().trades().get(0);
        try (ActivityController<TradeActivity> c = Robolectric.buildActivity(TradeActivity.class,
                TradeActivity.on(context(), TradeActivity.CLOSE, t.id)).setup()) {
            waitFor(c.get(), "出場價");
            field(c.get(), "這次賣幾顆（全部是 200）").setText("50");
            field(c.get(), "出場價（USDT）").setText("80");
            tap(c.get(), "看結果");
            waitFor(c.get(), "確定出場");
            tap(c.get(), "確定出場");
            c.recreate();
            waitFor(c.get(), "出場價");
            tap(c.get(), "看結果");
            until(c.get()::isFinishing);
        }
        assertEquals(t.qty.subtract(new BigDecimal("50")), app.ledger().trade(t.id).qty);
        assertEquals("賣掉的只有一塊", 1, app.ledger().trades().stream().filter(x -> !x.isOpen()).count());
    }

    @Test
    public void hedgeIsSavedOnceAndCoinsComeBack() {
        spot();
        assertEquals("避險前就可以開的 SOL", 1, app.board().openCount());
        try (ActivityController<HedgeActivity> c = Robolectric.buildActivity(HedgeActivity.class,
                HedgeActivity.open(context(), "BTCUSDT")).setup()) {
            waitFor(c.get(), "開下去會變怎樣");
            field(c.get(), "進場價（美元）").setText("100");
            c.recreate();
            HedgeActivity a = c.get();
            waitFor(a, "開下去會變怎樣");
            assertEquals("100", field(a, "進場價（美元）").getText().toString());
            tap(a, "避險全部");
            field(a, "押幾顆幣").setText("200");
            tap(a, "看結果");
            waitFor(a, "確定，記下來");
            assertNotNull(find(a, "一共避險 200 顆（100%），全部加起來剛好抵掉"));
            assertTrue("還沒確定就不能寫入", app.ledger().hedges().isEmpty());
            a.save();
            a.save(); // 連按兩下
            until(a::isFinishing);
        }
        assertEquals(1, app.ledger().hedges().size());
        Hedge h = app.ledger().hedges().get(0);
        assertFalse(h.beyondSpot);
        assertEquals("避險不影響別的幣", 1, app.board().openCount());
        try (ActivityController<HedgeActivity> c = Robolectric.buildActivity(HedgeActivity.class,
                HedgeActivity.close(context(), h.id)).setup()) {
            HedgeActivity a = c.get();
            waitFor(a, "平倉價");
            field(a, "這次平幾張（全部是 200）").setText("100");
            field(a, "平倉價（美元）").setText("80");
            tap(a, "看結果");
            waitFor(a, "確定平倉");
            assertTrue("還沒確定就不能寫入", app.ledger().hedge(h.id).isOpen());
            assertEquals(new BigDecimal("200"), app.ledger().hedge(h.id).size);
            tap(a, "確定平倉");
            until(a::isFinishing);
        }
        assertEquals(new BigDecimal("100"), app.ledger().hedge(h.id).size);
        assertEquals(224.82, app.ledger().exposure("BTCUSDT").spot.doubleValue(), 1e-9); // 125 − 100 − 0.0008 × 225
    }

    /** 補記以前開的單：離強平多遠要從現價算，不能從進場價算。 */
    @Test
    public void hedgeOutcomeStartsFromTodaysPrice() {
        spot();
        tw.tradegate.core.ledger.HedgeRequest q = new HedgeRequest();
        q.symbol = "BTCUSDT";
        q.kind = Hedge.Kind.USDT;
        q.entry = new BigDecimal("70");
        q.size = new BigDecimal("100");
        q.margin = new BigDecimal("700");
        q.openedAt = NOW - DAY;
        tw.tradegate.core.ledger.Exposure e = app.ledger().previewHedge(q);
        String all = HedgeText.outcome(e, q.kind, new BigDecimal("100.5"), true).toString();
        assertTrue(all, all.contains("現價已經超過強平價"));
        assertFalse(all, all.contains("再漲"));
        assertTrue(all, all.contains("一共避險 100 顆（50%），全部加起來等於持有 100 顆"));
        assertTrue(HedgeText.outcome(e, q.kind, new BigDecimal("70"), true).toString().contains("再漲 9.45%"));
    }

    /** 加開沒填收掉價：沿用原本的，並說它已經高過新的強平價。 */
    @Test
    public void addingUsesTheKeptClosePrice() {
        spot();
        HedgeRequest q = new HedgeRequest();
        q.symbol = "BTCUSDT";
        q.kind = Hedge.Kind.USDT;
        q.entry = new BigDecimal("100");
        q.size = new BigDecimal("50");
        q.margin = new BigDecimal("750");
        q.closeAbove = new BigDecimal("110");
        q.openedAt = NOW - DAY;
        app.ledger().openHedge(q);
        q.margin = q.closeAbove = null;
        String all = HedgeText.outcome(app.ledger().previewHedge(q), q.kind, new BigDecimal("100"), true).toString();
        assertTrue(all, all.contains("沿用原本的收掉價 110"));
        assertTrue(all, all.contains(HedgeText.ABOVE_LIQUIDATION));
        assertFalse(all, all.contains("你沒填"));
    }

    /** 把補的錢當成總數、資金費填錯單位、把 1 張當 1 顆，存之前都要說。 */
    @Test
    public void typosAreSaidBeforeSaving() {
        spot();
        Hedge h = hedge(Hedge.Kind.COIN, "100", "20");
        Ledger.HedgeEdit e = new Ledger.HedgeEdit();
        e.margin = new BigDecimal("5");
        String all = editing(h, e, "112");
        assertTrue(all, all.contains("保證金 20 顆 → 5 顆") && all.contains("現價已經超過強平價"));
        e = new Ledger.HedgeEdit();
        e.funding = new BigDecimal("50");
        assertTrue(editing(h, e, "100").contains("資金費超過這個倉位的 10%"));
        e = new Ledger.HedgeEdit();
        e.note = "只改備註";
        assertNull(editing(h, e, "100"));
        assertEquals("碰過強平價之後，存一次就不再提醒，所以要先問", HedgeText.STILL_THERE, HedgeText.editing(h, BigDecimal.ZERO,
                app.ledger().exposure("BTCUSDT"), app.ledger().previewEdit(h.id, e), BigDecimal.ZERO, new BigDecimal("100"), true));
        app.ledger().deleteHedge(h.id);
        HedgeRequest q = new HedgeRequest();
        q.symbol = "BTCUSDT";
        q.kind = Hedge.Kind.COIN;
        q.entry = new BigDecimal("100");
        q.size = BigDecimal.ONE;
        q.margin = BigDecimal.ONE;
        q.openedAt = NOW - DAY;
        assertTrue(HedgeText.outcome(app.ledger().previewHedge(q), q.kind, q.entry, true).toString().contains("全部避險約要 200 張"));
    }

    /** 現價要說是什麼時候讀的；超過一小時就警告。 */
    @Test
    public void hedgePriceSaysWhenItWasRead() {
        java.time.ZoneId utc = java.time.ZoneOffset.UTC;
        HedgeText.Line p = HedgeText.price(100.5, NOW - 60_000, NOW, utc);
        assertFalse(p.warn());
        assertTrue(p.text(), p.text().startsWith("現價 100.5（") && p.text().endsWith(" 讀取）"));
        p = HedgeText.price(100.5, NOW - 2 * 3_600_000L, NOW, utc);
        assertTrue(p.warn());
        assertTrue(p.text(), p.text().contains("現價是舊的"));
        assertTrue(HedgeText.price(null, 0, NOW, utc).warn());
    }

    /** 收掉價少打一位，存下去首頁會叫人拆掉保護：要先說。 */
    @Test
    public void closePriceBelowTheMarketIsSaidBeforeSaving() {
        spot();
        Hedge h = hedge(Hedge.Kind.COIN, "100", "20");
        Ledger.HedgeEdit e = new Ledger.HedgeEdit();
        e.closeAbove = new BigDecimal("50");
        assertTrue(editing(h, e, "100.5").contains("現價已經超過你填的收掉價"));
        e.closeAbove = new BigDecimal("105");
        assertNull(editing(h, e, "100.5"));
    }

    /** 現在這根 4 小時線的開盤時間，和它衝到多高（0 是沒有）。 */
    private static final long BAR = Math.floorDiv(NOW, 4 * 3_600_000L) * 4 * 3_600_000L, HR = 3_600_000L;
    private double spike;
    private Http net;

    private void barCloses() {
        clock.now = BAR + 4 * HR + 120_000;
        new Refresher(app.store, app.calendar, net, clock).refresh(app.watchlist().symbols(), clock.now + 300_000, new CoinStore.Run());
    }

    private Board.Row btc() {
        for (Board.Row r : app.board().rows) if (r.symbol().equals("BTCUSDT")) return r;
        throw new AssertionError();
    }

    private Hedge openHedge(long at) {
        HedgeRequest q = new HedgeRequest();
        q.symbol = "BTCUSDT";
        q.kind = Hedge.Kind.USDT;
        q.entry = new BigDecimal("100");
        q.size = new BigDecimal("5");
        q.margin = new BigDecimal("100");
        q.openedAt = at;
        return app.ledger().openHedge(q);
    }

    /** 修改頁開著的時候才更新到「碰過強平價」：存之前要先問，問過才不再提醒。 */
    @Test
    public void touchFoundWhileEditingIsAskedFirst() {
        spot();
        Hedge h = openHedge(NOW - HR);
        spike = 130;
        clock.now = BAR + 3 * HR;
        try (ActivityController<HedgeActivity> c = Robolectric.buildActivity(HedgeActivity.class, HedgeActivity.edit(context(), h.id)).setup()) {
            waitFor(c.get(), "進場均價（美元）");
            barCloses();
            assertEquals(tw.tradegate.core.ledger.Exposure.Touched.LIQUIDATION, btc().hedgeTouched);
            tap(c.get(), "記下來");
            waitFor(c.get(), HedgeText.STILL_THERE);
            assertFalse(c.get().isFinishing());
            tap(c.get(), "確定，記下來");
            until(c.get()::isFinishing);
        }
        assertEquals(tw.tradegate.core.ledger.Exposure.Touched.NONE, btc().hedgeTouched);
    }

    /** 標題叫人去確認還在不在時，一定要教怎麼處理，就算現價也過了收掉價。 */
    @Test
    public void touchedCardSaysWhatToDo() {
        spot();
        Hedge h = openHedge(NOW - HR);
        Ledger.HedgeEdit e = new Ledger.HedgeEdit();
        e.closeAbove = new BigDecimal("99");
        app.ledger().editHedge(h.id, e);
        spike = 130;
        barCloses();
        try (ActivityController<LedgerActivity> c = Robolectric.buildActivity(LedgerActivity.class).setup()) {
            waitFor(c.get(), "價格碰過估算的強平價");
            assertNotNull(find(c.get(), HedgeText.TOUCHED));
        }
    }

    /** 這根還沒收盤時存過修改，收盤後發現衝過強平價，一樣要提醒。 */
    @Test
    public void editBeforeTheBarClosesDoesNotHideTheSpike() {
        spot();
        Hedge h = openHedge(NOW - HR);
        spike = 130;
        clock.now = BAR + 3 * HR;
        try (ActivityController<HedgeActivity> c = Robolectric.buildActivity(HedgeActivity.class, HedgeActivity.edit(context(), h.id)).setup()) {
            waitFor(c.get(), "進場均價（美元）");
            tap(c.get(), "記下來");
            until(c.get()::isFinishing);
        }
        barCloses();
        assertEquals(tw.tradegate.core.ledger.Exposure.Touched.LIQUIDATION, btc().hedgeTouched);
    }

    /** 原本那筆可能已經被強平，再記一筆會併進去：先說。 */
    @Test
    public void addingToATouchedHedgeWarnsFirst() {
        spot();
        openHedge(NOW - HR);
        spike = 130;
        barCloses();
        try (ActivityController<HedgeActivity> c = Robolectric.buildActivity(HedgeActivity.class, HedgeActivity.open(context(), "BTCUSDT")).setup()) {
            waitFor(c.get(), "開下去會變怎樣");
            tap(c.get(), HedgeText.kind(Hedge.Kind.COIN));
            Shadows.shadowOf((android.app.AlertDialog) org.robolectric.shadows.ShadowAlertDialog.getLatestDialog()).clickOnItem(1);
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            field(c.get(), "進場價（美元）").setText("100");
            field(c.get(), "空幾顆").setText("5");
            tap(c.get(), "看結果");
            waitFor(c.get(), HedgeText.MAYBE_GONE);
        }
    }

    private String editing(Hedge h, Ledger.HedgeEdit e, String price) {
        return HedgeText.editing(h, BigDecimal.ZERO, app.ledger().exposure("BTCUSDT"), app.ledger().previewEdit(h.id, e),
                e.funding == null ? BigDecimal.ZERO : e.funding, new BigDecimal(price), false);
    }

    /** 平倉方式選錯，存之前要說出來。 */
    @Test
    public void closingSaysWhenTheLiquidationDoesNotFit() {
        spot();
        Hedge h = hedge(Hedge.Kind.USDT, "100", "1000");
        assertTrue(HedgeText.closing(app.ledger().previewCloseHedge(h.id, null, new BigDecimal("120"), NOW, false)).contains("已經超過估算的強平價"));
        assertTrue(HedgeText.closing(app.ledger().previewCloseHedge(h.id, null, new BigDecimal("80"), NOW, true)).contains("才會被強平"));
        assertFalse(HedgeText.closing(app.ledger().previewCloseHedge(h.id, null, new BigDecimal("80"), NOW, false)).contains("⚠"));
        assertFalse(HedgeText.closing(app.ledger().previewCloseHedge(h.id, null, new BigDecimal("109.5"), NOW, true)).contains("⚠"));
    }

    /** 補保證金、收掉價高過強平價要再按一次、打錯的可以刪。 */
    @Test
    public void hedgeCanBeToppedUpAndDeleted() {
        spot();
        Hedge h = hedge(Hedge.Kind.USDT, "100", "1000");
        try (ActivityController<HedgeActivity> c = Robolectric.buildActivity(HedgeActivity.class, HedgeActivity.edit(context(), h.id)).setup()) {
            HedgeActivity a = c.get();
            waitFor(a, "到目前為止的資金費");
            field(a, "現在總共押多少 USDT").setText("2000");
            field(a, "漲到多少就收掉（可不填）").setText("150");
            tap(a, "記下來");
            waitFor(a, "你填的收掉價比強平價高");
            assertNotNull(find(a, "保證金 1,000 USDT → 2,000 USDT"));
            assertNotNull(find(a, "強平價（估算） 109.45 → 119.4"));
            assertEquals(new BigDecimal("1000"), app.ledger().hedge(h.id).margin);
            tap(a, "確定，記下來");
            until(a::isFinishing);
        }
        assertEquals(new BigDecimal("2000"), app.ledger().hedge(h.id).margin);
        try (ActivityController<HedgeActivity> c = Robolectric.buildActivity(HedgeActivity.class, HedgeActivity.edit(context(), h.id)).setup()) {
            HedgeActivity a = c.get();
            tap(a, "整筆刪掉");
            android.app.AlertDialog ask = (android.app.AlertDialog) org.robolectric.shadows.ShadowDialog.getLatestDialog();
            ask.getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick();
            until(a::isFinishing);
        }
        assertTrue(app.ledger().hedges().isEmpty());
    }

    // ---- 真的按一輪 ----

    @Test
    public void typedTextSurvivesRotationAndSavesOnce() {
        try (ActivityController<TradeActivity> c = Robolectric.buildActivity(TradeActivity.class,
                TradeActivity.newTrade(context(), "SOLUSDT", Strategy.MID)).setup()) {
            waitFor(c.get(), "照這些數字算：");
            field(c.get(), "進場價（USDT）").setText("１０３．１");
            field(c.get(), "備註（可不填）").setText("打到一半");
            c.recreate();
            TradeActivity a = c.get();
            waitFor(a, "照這些數字算：");
            assertEquals("１０３．１", field(a, "進場價（USDT）").getText().toString());
            assertEquals("打到一半", field(a, "備註（可不填）").getText().toString());
            tap(a, "帶入算出的數量");
            a.save();
            a.save(); // 連按兩下
            waitFor(a, "已記下。SOL 的止損是");
        }
        List<Trade> all = app.ledger().trades();
        assertEquals(1, all.size());
        assertEquals(new BigDecimal("103.1"), all.get(0).entry);
        assertEquals("打到一半", all.get(0).note);
        assertEquals(List.of(), all.get(0).violations);
        // 看板馬上知道這個幣有持倉
        assertEquals(1, app.board().holdingCount);
        assertEquals(0, app.board().openCount());
    }

    @Test
    public void violationNeedsASecondTapThenSaves() {
        try (ActivityController<TradeActivity> c = Robolectric.buildActivity(TradeActivity.class,
                TradeActivity.newTrade(context(), "XRPUSDT", Strategy.MID)).setup()) {
            TradeActivity a = c.get();
            waitFor(a, "進場價");
            field(a, "進場價（USDT）").setText("100");
            field(a, "止損價（USDT）").setText("95");
            field(a, "數量").setText("1");
            tap(a, "記下來");
            waitFor(a, "這筆會記成違規");
            field(a, "數量").setText("2"); // 改了內容，提醒要重新來
            assertNull(find(a, "這筆會記成違規"));
            tap(a, "記下來");
            tap(a, "照樣記下來");
            waitFor(a, "已記下");
        }
        assertEquals(Violation.Kind.GATE_NO_OPEN, app.ledger().trades().get(0).violations.get(0).kind);
    }

    @Test
    public void moveThenClose() {
        holdings();
        String sol = app.ledger().holdings().get(0).id;
        try (ActivityController<TradeActivity> c = Robolectric.buildActivity(TradeActivity.class,
                TradeActivity.on(context(), TradeActivity.MOVE, sol)).setup()) {
            waitFor(c.get(), "新的止損價");
            assertFalse("帶入今天的止損", field(c.get(), "新的止損價（USDT）").getText().toString().isEmpty());
            tap(c.get(), "記下來");
            waitFor(c.get(), "把止損單改成同一個價格");
        }
        assertEquals(2, app.ledger().trade(sol).stops.size());
        try (ActivityController<TradeActivity> c = Robolectric.buildActivity(TradeActivity.class,
                TradeActivity.on(context(), TradeActivity.CLOSE, sol)).setup()) {
            waitFor(c.get(), "出場價");
            field(c.get(), "出場價（USDT）").setText("120");
            tap(c.get(), "看結果");
            waitFor(c.get(), "▲ 賺");
            tap(c.get(), "確定出場");
            until(() -> c.get().isFinishing());
        }
        assertFalse(app.ledger().trade(sol).isOpen());
    }

    @Test
    public void restartAfterHaltNeedsConfirmation() {
        halt();
        try (ActivityController<LedgerActivity> c = Robolectric.buildActivity(LedgerActivity.class).setup()) {
            tap(c.get(), "中期重新開始");
            android.app.AlertDialog d = (android.app.AlertDialog) org.robolectric.shadows.ShadowDialog.getLatestDialog();
            assertEquals("還沒按確定", DrawdownLines.Level.STOP, app.book().mid);
            d.getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick();
            until(() -> find(c.get(), "未結束") != null && find(c.get(), "中期停手") == null);
        }
        assertEquals(DrawdownLines.Level.NORMAL, app.book().mid);
        assertEquals(20, app.ledger().trades().size());
    }

    // ---- App.book ----

    @Test
    public void bookHasRealHoldingsAccountAndLevels() {
        holdings();
        halt();
        Board.Book b = app.book();
        assertTrue(b.readable);
        assertEquals(3, b.holdings.size());
        assertEquals(10_000, b.account.equity, 0);
        assertEquals(0.01, b.account.openRisk, 1e-9); // 兩筆中期各 0.5%，長期不占
        assertTrue(b.account.heldSymbols.containsAll(List.of("SOLUSDT", "BTCUSDT", "ETHUSDT")));
        assertEquals(DrawdownLines.Level.STOP, b.mid);
        assertEquals(DrawdownLines.Level.NORMAL, b.shortTerm);
        app.ledger().acknowledgeHalt(Strategy.MID, app.watchlist().symbols(), app.settings.risk());
        assertEquals(DrawdownLines.Level.NORMAL, app.book().mid);
    }

    /** 門檻用減半前的風險和現在的清單決定。 */
    @Test
    public void bookUsesTheWatchlistToPickThresholds() {
        for (int i = 0; i < 12; i++) closed("XRPUSDT", NOW - (60 - i) * DAY, "90"); // 連虧 12：嚴的停，一般的不停
        assertEquals(DrawdownLines.Level.NORMAL, app.book().mid);
        assertTrue(app.watchlist().importJson(new JSONArray(List.of("BTCUSDT", "ETHUSDT")), List.of()).ok);
        assertEquals(DrawdownLines.Level.STOP, app.book().mid);
        app.settings.setRisk(0.01);
        assertEquals(DrawdownLines.Level.NORMAL, app.book().mid);
    }

    @Test
    public void unreadableLedgerNeverSaysOpen() {
        assertEquals(Plan.Verdict.OPEN, app.board().rows.get(2).mid.verdict);
        kv.put("ledger", "{\"format\":\"trade-gate-ledger\",\"version\":99}");
        assertFalse(app.book().readable);
        assertEquals(0, app.board().openCount());
        kv.put("ledger", "garbage"); // 會被換成空的帳本，但不能當成沒有持倉
        for (int i = 0; i < 2; i++) assertEquals(Plan.Verdict.UNKNOWN, app.board().rows.get(2).mid.verdict);
        app.ledger().confirmLoss();
        assertEquals(Plan.Verdict.OPEN, app.board().rows.get(2).mid.verdict);
        // 儲存本身讀不到
        App bad = new App(new tw.tradegate.core.Kv() {
            @Override
            public String get(String key) {
                if (key.equals("ledger")) throw new java.io.UncheckedIOException(new java.io.IOException("disk"));
                return kv.get(key);
            }

            @Override
            public void put(String key, String value) {
                kv.put(key, value);
            }
        }, clock, app.http, null, 1);
        assertFalse(bad.book().readable);
        assertEquals(0, bad.board().openCount());
    }

    // ---- 匯出、匯入 ----

    @Test
    public void exportThenImportThroughThePicker() throws Exception {
        holdings();
        Uri file = Uri.parse("content://test/ledger.json");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Shadows.shadowOf(context().getContentResolver()).registerOutputStream(file, out);
        try (ActivityController<TransferActivity> c = Robolectric.buildActivity(TransferActivity.class).setup()) {
            tap(c.get(), "匯出 JSON");
            Intent asked = Shadows.shadowOf(c.get()).getNextStartedActivityForResult().intent;
            assertEquals(Intent.ACTION_CREATE_DOCUMENT, asked.getAction());
            Shadows.shadowOf(c.get()).receiveResult(asked, Activity.RESULT_OK, new Intent().setData(file));
            waitFor(c.get(), "已匯出。");
        }
        byte[] saved = out.toByteArray();
        assertTrue(new String(saved, StandardCharsets.UTF_8).contains("trade-gate-ledger"));

        // 換一支手機：清單裡沒有 SOL，但手機上有 DOGE 的持倉
        List<Trade> before = app.ledger().trades();
        kv.put("ledger", null);
        app.watchlist().importJson(new JSONArray(List.of("DOGEUSDT", "BTCUSDT")), List.of());
        app.ledger().open(request("DOGEUSDT", NOW - DAY));
        Shadows.shadowOf(context().getContentResolver()).registerInputStreamSupplier(file, () -> new ByteArrayInputStream(saved));
        try (ActivityController<TransferActivity> c = Robolectric.buildActivity(TransferActivity.class).setup()) {
            tap(c.get(), "選檔案");
            Intent asked = Shadows.shadowOf(c.get()).getNextStartedActivityForResult().intent;
            Shadows.shadowOf(c.get()).receiveResult(asked, Activity.RESULT_OK, new Intent().setData(file));
            waitFor(c.get(), "會加入 " + before.size() + " 筆");
            assertEquals("還沒按確定", 1, app.ledger().trades().size());
            c.recreate();
            tap(c.get(), "確定匯入");
            waitFor(c.get(), "已加入 " + before.size() + " 筆");
            waitFor(c.get(), "已加到觀察清單最後面：SOL、ETH");
        }
        assertEquals(before.size() + 1, app.ledger().trades().size());
        assertEquals(List.of("DOGEUSDT", "BTCUSDT", "SOLUSDT", "ETHUSDT"), app.watchlist().symbols());
        // 也換清單：DOGE 有持倉，要留著
        TransferActivity.updateList(app, new JSONArray(List.of("XRPUSDT")));
        assertTrue(app.watchlist().symbols().containsAll(List.of("XRPUSDT", "DOGEUSDT", "SOLUSDT", "BTCUSDT", "ETHUSDT")));
    }

    @Test
    public void badFilesAreExplained() throws Exception {
        byte[] big = new byte[TransferActivity.MAX_BYTES + 1];
        Arrays.fill(big, (byte) ' ');
        for (byte[] bytes : new byte[][] {big, {(byte) 0xFF, (byte) 0xFE, 0}}) {
            try {
                TransferActivity.readText(new ByteArrayInputStream(bytes));
                fail();
            } catch (TransferActivity.FileProblem e) {
                assertTrue(e.getMessage(), e.getMessage().contains("帳本"));
            }
        }
        assertEquals(TransferActivity.MAX_BYTES, TransferActivity.readText(
                new ByteArrayInputStream(Arrays.copyOf(big, TransferActivity.MAX_BYTES))).length());
        assertNotNull(TransferActivity.check(app.ledger(), "[]").error);
        assertTrue(TransferActivity.check(app.ledger(), "{\"format\":\"trade-gate-ledger\",\"version\":99}").error.contains("新版"));
        String text = app.ledger().exportJson("not a list");
        assertNull(TransferActivity.check(app.ledger(), text).error);
        assertNull(TransferActivity.check(app.ledger(), text).coins);
    }

    @Test
    public void importPreviewLooks() {
        holdings();
        String text = app.ledger().exportJson(app.watchlist().exportJson().toString());
        kv.put("ledger", null);
        app.ledger().open(request("SOLUSDT", NOW - DAY));
        Uri file = Uri.parse("content://test/in.json");
        Shadows.shadowOf(context().getContentResolver()).registerInputStreamSupplier(file,
                () -> new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)));
        shots("transfer", TransferActivity.class, null, "匯出 CSV", null);
        shots("transfer-preview", TransferActivity.class, null, "選檔案", a -> {
            tap(a, "選檔案");
            Shadows.shadowOf(a).receiveResult(Shadows.shadowOf(a).getNextStartedActivityForResult().intent,
                    Activity.RESULT_OK, new Intent().setData(file));
            waitFor(a, "有 1 筆衝突");
        });
    }
}
