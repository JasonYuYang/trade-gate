package tw.tradegate.core.ledger;

import static org.junit.Assert.*;
import static tw.tradegate.core.ledger.L.*;

import org.json.JSONObject;
import org.junit.Test;

import tw.tradegate.core.ledger.LedgerException.Code;
import tw.tradegate.rules.Allocator;
import tw.tradegate.rules.DrawdownLines;
import tw.tradegate.rules.Strategy;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/** 長期現貨和空單並存，以及避險空單進帳本之後的事（docs/hedge.md）。 */
public class HedgeLedgerTest {
    private final L l = new L();
    private final Ledger ledger = l.ledger;

    private Trade spot(String entry, String qty) {
        OpenRequest q = longTerm("BTCUSDT");
        q.entry = d(entry);
        q.qty = d(qty);
        q.equity = d("1000000");
        return ledger.open(q);
    }

    static HedgeRequest hedge(Hedge.Kind kind, String entry, String size, String margin) {
        HedgeRequest q = new HedgeRequest();
        q.symbol = "BTCUSDT";
        q.kind = kind;
        q.entry = d(entry);
        q.size = d(size);
        q.margin = d(margin);
        q.openedAt = T0 + HOUR;
        return q;
    }

    static Hedge edit(Ledger l, String id, BigDecimal margin, BigDecimal above, BigDecimal funding, String note) {
        Ledger.HedgeEdit e = new Ledger.HedgeEdit();
        e.margin = margin;
        e.closeAbove = above;
        e.funding = funding;
        e.note = note;
        return l.editHedge(id, e);
    }

    private Exposure btc() {
        return ledger.exposure("BTCUSDT");
    }

    private static void near(String want, BigDecimal got) {
        assertEquals(Double.parseDouble(want), got.doubleValue(), 1e-6);
    }

    // ---- 長期現貨加訊號空單 ----

    @Test
    public void signalShortGoesWithLongTermSpotInEitherOrder() {
        ledger.open(longTerm("BTCUSDT"));
        assertEquals(java.util.Set.of("BTCUSDT"), ledger.account(null).shortAllowed);
        OpenRequest q = shortBtc();
        q.equity = d("100000");
        Trade t = ledger.open(q);
        assertEquals(List.of(), kinds(t));
        assertEquals("空單照樣占風險額度", t.occupiedRisk(), ledger.account(null).openRisk, 0);
        assertTrue("已經有空單，不能再開第二筆", ledger.account(null).shortAllowed.isEmpty());
        rejects(Code.ALREADY_OPEN, () -> ledger.open(shortBtc()));

        L other = new L();
        other.ledger.open(shortBtc());
        other.ledger.open(longTerm("BTCUSDT"));
        assertEquals(2, other.ledger.holdings().size());
        // 做多不放寬
        L third = new L();
        third.ledger.open(longTerm("BTCUSDT"));
        rejects(Code.ALREADY_OPEN, () -> third.ledger.open(mid("BTCUSDT")));
    }

    /** 只懂版本 1 的 App 會把並存當成壞檔、換成空的；沒用到的就要維持 1。 */
    @Test
    public void versionIsTwoOnlyWhenAnOldAppCouldNotReadIt() {
        ledger.open(longTerm("BTCUSDT"));
        ledger.open(mid("SOLUSDT"));
        assertEquals(1, new JSONObject(ledger.exportJson(null)).getInt("version"));
        Trade t = ledger.open(shortBtc());
        assertEquals(2, new JSONObject(ledger.exportJson(null)).getInt("version"));
        ledger.close(t.id, d("90"), T0 + 5 * HOUR, Trade.ExitReason.MANUAL);
        assertEquals(1, new JSONObject(ledger.exportJson(null)).getInt("version"));
        Hedge h = ledger.openHedge(hedge(Hedge.Kind.USDT, "100", "5", "250"));
        ledger.closeHedge(h.id, null, d("90"), T0 + 6 * HOUR, false);
        assertEquals(2, new JSONObject(ledger.exportJson(null)).getInt("version"));
    }

    /** 分批賣的，舊 App 匯入會把賣掉的那塊當成新的一筆，同樣的幣算兩次。 */
    @Test
    public void partialSaleAsksOldAppsToUpdate() {
        Trade t = ledger.open(longTerm("BTCUSDT"));
        ledger.close(t.id, t.qty.divide(d("2")), d("120"), T0 + 5 * HOUR, Trade.ExitReason.REBALANCE);
        assertEquals(2, new JSONObject(ledger.exportJson(null)).getInt("version"));
    }

    /** 套牢的人：總資金是現在的價值，不能拿當初的買進價去扣。 */
    @Test
    public void longTermSpotUsesTodaysPriceForCash() {
        spot("90000", "1");
        assertEquals(90_045, ledger.account(70_000.0).cashUsed, 100);
        assertEquals(60_000, ledger.account(70_000.0, Map.of("BTCUSDT", 60_000.0)).cashUsed, 1e-9);
        OpenRequest q = shortBtc();
        q.entry = d("60000");
        q.stop = d("63000");
        q.qty = q.computedQty = d("0.1");
        q.signalClose = d("60000");
        q.equity = d("70000");
        q.risk = 0.01;
        assertEquals(List.of(Violation.Kind.INSUFFICIENT_FUNDS), kinds(ledger.previewOpen(q)));
        q.prices = Map.of("BTCUSDT", 60_000.0);
        assertEquals("補記以前的單，不能拿現價算", List.of(Violation.Kind.INSUFFICIENT_FUNDS), kinds(ledger.previewOpen(q)));
        q.openedAt = l.clock.now - HOUR;
        assertEquals(List.of(), kinds(ledger.previewOpen(q)));
    }

    /** 之後漲很多，補記當時夠錢的單不能說成資金不足；違規會永久留著。 */
    @Test
    public void backfilledTradeIsNotJudgedByTodaysPrice() {
        spot("60000", "1");
        OpenRequest q = shortBtc();
        q.entry = d("60000");
        q.stop = d("63000");
        q.qty = q.computedQty = d("0.1");
        q.signalClose = d("60000");
        q.equity = d("70000");
        q.risk = 0.01;
        q.prices = Map.of("BTCUSDT", 120_000.0);
        assertEquals(List.of(), kinds(ledger.previewOpen(q)));
    }

    @Test
    public void longTermCanBeSoldInParts() {
        Trade t = spot("100", "10");
        Trade sold = ledger.close(t.id, d("4"), d("120"), T0 + HOUR, Trade.ExitReason.REBALANCE);
        assertEquals(d("4"), sold.qty);
        assertEquals(d("6"), ledger.trade(t.id).qty);
        assertTrue(ledger.trade(t.id).isOpen());
        rejects(Code.BAD_SIZE, () -> ledger.close(t.id, d("6.1"), d("120"), T0 + HOUR, Trade.ExitReason.REBALANCE));
        Trade m = ledger.open(mid("SOLUSDT"));
        rejects(Code.BAD_SIZE, () -> ledger.close(m.id, d("1"), d("120"), T0 + HOUR, Trade.ExitReason.MANUAL));
    }

    // ---- 避險單 ----

    @Test
    public void hedgeStaysOutOfRiskStatsAndTheStopLine() {
        spot("60000", "20");
        for (int i = 0; i < 20; i++) {
            Hedge h = ledger.openHedge(hedge(Hedge.Kind.USDT, "60000", "1", "20000"));
            ledger.closeHedge(h.id, null, d("66000"), T0 + 2 * HOUR, false);
            assertTrue(ledger.hedge(h.id).pnl().signum() < 0);
        }
        for (Strategy s : Strategy.values()) {
            Stats st = ledger.stats(s, List.of("BTCUSDT"), 0.005);
            assertEquals(0, st.count);
            assertEquals(DrawdownLines.Level.NORMAL, st.level);
        }
        ledger.openHedge(hedge(Hedge.Kind.USDT, "60000", "1", "20000"));
        Allocator.Account a = ledger.account(null, Map.of("BTCUSDT", 60_000.0));
        assertEquals(0, a.openRisk, 0);
        assertEquals("保證金占現金", 1_200_000 + 20_000 + 48, a.cashUsed, 1e-6);
        assertEquals("名目占合約上限", 60_000, a.futuresNotionalUsed, 1e-6);
        assertTrue(a.shortAllowed.contains("BTCUSDT"));
        assertTrue(a.heldSymbols.contains("BTCUSDT"));
    }

    /** 規格驗收 2：1 顆現貨，幣本位 300 張。 */
    @Test
    public void netExposureCountsEverything() {
        spot("60000", "1");
        ledger.openHedge(hedge(Hedge.Kind.COIN, "60000", "300", "0.5"));
        near("0.5", btc().net());
        near("0", btc().uncovered());
        assertEquals(-6000, btc().spotPnl(d("54000")).doubleValue(), 160);
        assertEquals(3000, btc().hedgePnl(d("54000")).doubleValue(), 50);
        OpenRequest q = shortBtc();
        q.qty = q.computedQty = d("0.8");
        ledger.open(q);
        near("-0.3", btc().net());
        near("0", btc().uncovered());
    }

    @Test
    public void moreThanTheSpotIsRecordedButMarked() {
        spot("60000", "0.999"); // 買 1 顆扣掉手續費
        Hedge ok = ledger.openHedge(hedge(Hedge.Kind.USDT, "60000", "1", "20000"));
        assertFalse(ok.beyondSpot);
        assertTrue(ledger.account(null).shortAllowed.contains("BTCUSDT"));
        near("0.201", ledger.previewHedge(hedge(Hedge.Kind.USDT, "60000", "0.2", "4000")).uncovered());
        assertEquals("預覽不寫入", 1, ledger.hedges().size());
        Hedge over = ledger.openHedge(hedge(Hedge.Kind.USDT, "60000", "0.2", "4000"));
        assertTrue(over.beyondSpot);
        assertEquals("同一種合約併成一筆", 1, ledger.hedges().size());
        OpenRequest more = shortBtc();
        assertTrue(kinds(ledger.previewOpen(more)).contains(Violation.Kind.HEDGE_UNCOVERED));
        assertFalse("空單超過現貨時，同一個幣不能再加空", ledger.account(null).shortAllowed.contains("BTCUSDT"));
        spot("60000", "1");
        near("0", btc().uncovered());
        assertTrue("標記不會消失", ledger.hedge(over.id).beyondSpot);
    }

    @Test
    public void sellingTheSpotLeavesTheShortUncovered() {
        Trade t = spot("60000", "1");
        ledger.openHedge(hedge(Hedge.Kind.USDT, "60000", "0.6", "20000"));
        ledger.close(t.id, d("0.4"), d("60000"), T0 + 2 * HOUR, Trade.ExitReason.REBALANCE);
        near("0", btc().uncovered());
        ledger.close(t.id, d("60000"), T0 + 3 * HOUR, Trade.ExitReason.REBALANCE);
        near("0.6", btc().uncovered());
        assertTrue("還有空單，不能從清單刪掉", ledger.account(null).heldSymbols.contains("BTCUSDT"));
        assertEquals("存了要讀得回來", 1, new Ledger(l.kv, l.clock).hedges().size());
    }

    /** 1 顆、600 張，漲到 120,000 平倉：真的只剩 0.5 顆。合計在任何價格都要等於真的。 */
    @Test
    public void coinLossComesOutOfTheSpot() {
        spot("60000", "1");
        Hedge h = ledger.openHedge(hedge(Hedge.Kind.COIN, "60000", "600", "1"));
        Ledger.HedgeClose c = ledger.previewCloseHedge(h.id, null, d("120000"), T0 + 2 * HOUR, false);
        assertEquals(1, c.spotBefore.doubleValue(), 0);
        assertEquals(0.4988, c.spotAfter.doubleValue(), 1e-9); // 成本 0.0008 × 1.5
        assertTrue("預覽不寫入", ledger.hedge(h.id).isOpen());
        ledger.closeHedge(h.id, null, d("120000"), T0 + 2 * HOUR, false);
        near("0.4988", btc().spot);
        for (String p : new String[] {"60000", "120000", "240000"}) {
            double price = Double.parseDouble(p), total = 0;
            for (Trade t : ledger.trades()) total += t.pnlAt(t.isOpen() ? d(p) : t.exit).doubleValue();
            for (Hedge x : ledger.hedges()) total += x.usdt(x.pnl(), x.exit).doubleValue();
            assertEquals(p, 0.4988 * price - 60_000, total, 450); // 差的是現貨成本，來回 0.26%
        }
        assertEquals(Trade.ExitReason.HEDGE_LOSS, ledger.trades().get(1).exitReason);
    }

    @Test
    public void coinProfitJoinsTheSpotAndCanBeHedgedAgain() {
        spot("60000", "1");
        Hedge h = ledger.openHedge(hedge(Hedge.Kind.COIN, "60000", "600", "1"));
        ledger.closeHedge(h.id, null, d("40000"), T0 + 2 * HOUR, false);
        near("1.498", btc().spot);
        assertFalse(ledger.openHedge(hedge(Hedge.Kind.COIN, "40000", "599", "1")).beyondSpot);
        // USDT 本位的賺賠是 USDT，不動現貨
        L other = new L();
        other.ledger.open(longTerm("BTCUSDT"));
        Hedge u = other.ledger.openHedge(hedge(Hedge.Kind.USDT, "100", "10", "500"));
        other.ledger.closeHedge(u.id, null, d("90"), T0 + 2 * HOUR, false);
        near("10", other.ledger.exposure("BTCUSDT").spot);
    }

    @Test
    public void liquidatedHedgeLosesTheWholeMargin() {
        spot("60000", "1");
        Hedge h = ledger.openHedge(hedge(Hedge.Kind.COIN, "60000", "600", "0.2"));
        assertFalse(btc().dead(d("74000")));
        assertTrue(btc().dead(d("75000")));
        assertEquals("不能繼續照公式算成還鎖著", 0.7992 * 120_000, btc().value(d("120000")).doubleValue(), 1e-6);
        ledger.closeHedge(h.id, null, d("74625"), T0 + 2 * HOUR, true);
        near("0.7992", btc().spot);
    }

    @Test
    public void hedgeCanBeClosedInParts() {
        spot("60000", "1");
        Hedge h = ledger.openHedge(hedge(Hedge.Kind.COIN, "60000", "600", "0.9"));
        edit(ledger, h.id, null, d("90000"), d("0.03"), "x");
        Ledger.HedgeClose c = ledger.closeHedge(h.id, d("200"), d("60000"), T0 + 2 * HOUR, false);
        Hedge rest = ledger.hedge(h.id);
        assertEquals(d("400"), rest.size);
        near("0.6", rest.margin);
        near("0.02", rest.funding);
        near("0.3", c.closed.margin);
        near("0.01", c.closed.funding);
        assertEquals(d("90000"), rest.closeAbove);
        rejects(Code.BAD_SIZE, () -> ledger.closeHedge(h.id, d("401"), d("60000"), T0 + 3 * HOUR, false));
        rejects(Code.BAD_SIZE, () -> ledger.closeHedge(h.id, d("0.5"), d("60000"), T0 + 3 * HOUR, false));
        rejects(Code.ALREADY_CLOSED, () -> ledger.closeHedge(c.closed.id, null, d("60000"), T0 + 3 * HOUR, false));
    }

    @Test
    public void badHedgesAreRefused() {
        HedgeRequest sol = hedge(Hedge.Kind.USDT, "100", "1", "50");
        sol.symbol = "SOLUSDT";
        rejects(Code.MARKET_NOT_ALLOWED, () -> ledger.openHedge(sol));
        rejects(Code.BAD_SIZE, () -> ledger.openHedge(hedge(Hedge.Kind.COIN, "60000", "1.5", "1")));
        rejects(Code.HEDGE_MARGIN, () -> ledger.openHedge(hedge(Hedge.Kind.COIN, "60000", "600", "0.004")));
        HedgeRequest low = hedge(Hedge.Kind.USDT, "60000", "1", "20000");
        low.closeAbove = d("60000");
        rejects(Code.CLOSE_TOO_LOW, () -> ledger.openHedge(low));
        assertTrue(ledger.hedges().isEmpty());
    }

    /** 中期現貨碰到止損就會賣掉：算進合計，但不能拿來掩護避險空單。 */
    @Test
    public void midTermSpotIsCountedButDoesNotCover() {
        ledger.open(mid("BTCUSDT"));
        BigDecimal mid = btc().midSpot;
        assertTrue(mid.signum() > 0);
        ledger.openHedge(hedge(Hedge.Kind.USDT, "100", "1", "50"));
        near("1", btc().uncovered());
        assertEquals(0, mid.subtract(d("1")).compareTo(btc().net()));
    }

    /** 同一種合約是同一個倉位：自己看會先爆的那筆，要跟著合起來的強平價走。 */
    @Test
    public void hedgesOfOneKindDieTogether() {
        spot("60000", "2");
        // 併倉之前的兩支手機各記一筆，匯入後會有兩筆
        L phone = new L();
        phone.ledger.openHedge(hedge(Hedge.Kind.USDT, "60000", "1", "57000"));
        ledger.openHedge(hedge(Hedge.Kind.USDT, "60000", "1", "3000"));
        ledger.importJson(phone.ledger.exportJson(null));
        assertEquals(2, ledger.hedges().size());
        BigDecimal p = d("70000"); // 第一筆單獨看 62,686 就爆；合起來 89,552
        assertFalse(btc().dead(p));
        assertEquals(-20_000 - 2 * 104, btc().hedgePnl(p).doubleValue(), 1e-6);
        assertEquals("保證金全賠，加上早就付掉的開倉成本", -60_096, btc().hedgePnl(d("90000")).doubleValue(), 1e-6);
    }

    /** 交易所把同一種空單併成一筆：600 張 @100,000 加 540 張 @90,000，均價是 95,000，不是 95,263。 */
    @Test
    public void addingJoinsThePositionLikeTheExchange() {
        spot("90000", "2");
        Hedge a = ledger.openHedge(hedge(Hedge.Kind.COIN, "100000", "600", "0.6"));
        HedgeRequest q = hedge(Hedge.Kind.COIN, "90000", "540", "0.6");
        q.note = "再跌一點";
        Hedge h = ledger.openHedge(q);
        assertEquals(a.id, h.id);
        assertEquals(d("1140"), h.size);
        near("95000", h.entry);
        near("1.2", h.margin);
        near("1.2", h.coins());
        assertEquals("加開 540 張 @90000（再跌一點）", h.note);
        Ledger.HedgeClose c = ledger.closeHedge(h.id, d("570"), d("70000"), T0 + 2 * HOUR, false);
        // 57,000 × (1/70,000 − 1/95,000) = 0.2142857，再扣成本 0.0008 × (0.6 + 0.8142857)
        assertEquals(0.2142857 - 0.0008 * 1.4142857, c.closed.pnl().doubleValue(), 1e-7);

        L u = new L();
        u.ledger.openHedge(hedge(Hedge.Kind.USDT, "100000", "0.25", "10000"));
        HedgeRequest more = hedge(Hedge.Kind.USDT, "110000", "0.75", "1");
        more.margin = null; // 全倉：加開沒有再放錢
        Hedge j = u.ledger.openHedge(more);
        near("107500", j.entry);
        near("10000", j.margin);
        rejects(Code.MISSING_FIELD, () -> {
            HedgeRequest first = hedge(Hedge.Kind.COIN, "60000", "1", "1");
            first.margin = null;
            u.ledger.openHedge(first);
        });
    }

    @Test
    public void toppingUpTheMarginMovesTheLiquidationPrice() {
        spot("60000", "2");
        Hedge h = ledger.openHedge(hedge(Hedge.Kind.USDT, "100000", "0.5", "5000"));
        assertTrue(btc().dead(d("112000")));
        edit(ledger, h.id, d("10000"), null, null, "");
        assertFalse(btc().dead(d("112000")));
        near("119402.985075", btc().liquidation(Hedge.Kind.USDT));
        edit(ledger, h.id, null, null, null, "");
        near("10000", ledger.hedge(h.id).margin);
    }

    /** 交易所給的是從開倉到現在的合計，照抄就要對。 */
    @Test
    public void fundingIsTheTotalSinceOpeningEvenAfterClosingPart() {
        spot("60000", "2");
        Hedge h = ledger.openHedge(hedge(Hedge.Kind.USDT, "60000", "1", "20000"));
        edit(ledger, h.id, null, null, d("100"), "");
        ledger.closeHedge(h.id, d("0.5"), d("60000"), T0 + 2 * HOUR, false);
        near("100", ledger.fundingTotal(h.id));
        edit(ledger, h.id, null, null, d("120"), "");
        near("120", ledger.fundingTotal(h.id));
        ledger.closeHedge(h.id, null, d("60000"), T0 + 3 * HOUR, false);
        BigDecimal sum = BigDecimal.ZERO;
        for (Hedge x : ledger.hedges()) sum = sum.add(x.funding);
        near("120", sum);
    }

    /** 平過一部分、加開又打錯：改數量和均價就好，不用整筆刪掉，資金費也不會重複算。 */
    @Test
    public void typosAreFixedInPlace() {
        spot("60000", "2");
        Hedge h = ledger.openHedge(hedge(Hedge.Kind.USDT, "60000", "1", "20000"));
        edit(ledger, h.id, null, null, d("400"), "");
        ledger.closeHedge(h.id, d("0.5"), d("60000"), T0 + 2 * HOUR, false);
        assertTrue(ledger.openHedge(hedge(Hedge.Kind.USDT, "60000", "5", "10000")).beyondSpot);
        Ledger.HedgeEdit e = new Ledger.HedgeEdit();
        e.size = d("1");
        e.entry = d("61000");
        e.margin = d("20000");
        e.funding = d("500");
        near("1", ledger.previewEdit(h.id, e).hedged);
        assertEquals("預覽不寫入", 0, ledger.hedge(h.id).size.compareTo(d("5.5")));
        Hedge fixed = ledger.editHedge(h.id, e);
        assertEquals(d("61000"), fixed.entry);
        assertFalse(fixed.beyondSpot);
        near("300", fixed.funding);
        near("500", ledger.fundingTotal(h.id));
        e.size = d("3");
        assertTrue("改完超過現貨一樣要標", ledger.editHedge(h.id, e).beyondSpot);
    }

    @Test
    public void mistakesCanBeDeletedButClosedOnesStay() {
        spot("60000", "1");
        Hedge h = ledger.openHedge(hedge(Hedge.Kind.USDT, "60000", "1", "20000"));
        ledger.closeHedge(h.id, d("0.4"), d("60000"), T0 + 2 * HOUR, false);
        ledger.deleteHedge(h.id);
        assertEquals(1, ledger.hedges().size());
        rejects(Code.ALREADY_CLOSED, () -> ledger.deleteHedge(ledger.hedges().get(0).id));

        // 刪掉之後，舊 App 還是看不懂「避險空單比現貨多」這個違規
        L o = new L();
        Hedge naked = o.ledger.openHedge(hedge(Hedge.Kind.USDT, "100", "20", "1000"));
        o.ledger.open(shortBtc());
        o.ledger.deleteHedge(naked.id);
        assertEquals(2, new JSONObject(o.ledger.exportJson(null)).getInt("version"));
    }

    /** 訊號空單和避險在交易所是同一個倉位。 */
    @Test
    public void signalShortBringsLiquidationCloser() {
        spot("60000", "1");
        ledger.openHedge(hedge(Hedge.Kind.USDT, "100", "0.5", "10"));
        assertNull(btc().mergedLiquidation());
        OpenRequest q = shortBtc();
        q.qty = q.computedQty = d("0.5");
        q.entry = d("100");
        ledger.open(q);
        near("109.452736", btc().mergedLiquidation()); // (50 + 50 + 10) ÷ 1.005；單獨看是 119.4
    }

    /** 現貨賣光、又記了中期做多：避險賺到的幣還是要收得進來，存檔也讀得回來。 */
    @Test
    public void coinProfitIsKeptBesideAMidTermLong() {
        Trade s = spot("100", "10");
        Hedge h = ledger.openHedge(hedge(Hedge.Kind.COIN, "100", "10", "10"));
        ledger.close(s.id, d("100"), T0 + HOUR, Trade.ExitReason.REBALANCE);
        ledger.open(mid("BTCUSDT"));
        ledger.closeHedge(h.id, null, d("80"), T0 + 2 * HOUR, false);
        assertTrue(btc().spot.signum() > 0);
        assertEquals(ledger.trades(), new Ledger(l.kv, l.clock).trades());
        L other = new L();
        other.ledger.importJson(ledger.exportJson(null));
        assertEquals(ledger.trades(), other.ledger.trades());
        // 反過來不放行：手上有那些幣，就不能再開做多
        ledger.close(ledger.trades().get(1).id, d("110"), T0 + 3 * HOUR, Trade.ExitReason.MANUAL);
        rejects(Code.ALREADY_OPEN, () -> ledger.open(mid("BTCUSDT")));
    }

    /** 全平之後也要看得到總帳：現貨、付掉的、已平的避險加起來。 */
    @Test
    public void pastResultsStayOnTheCoin() {
        spot("60000", "1");
        assertNull(btc().pastPnl);
        Hedge h = ledger.openHedge(hedge(Hedge.Kind.COIN, "60000", "600", "1"));
        ledger.closeHedge(h.id, null, d("120000"), T0 + 2 * HOUR, false);
        double all = btc().soldPnl.add(btc().pastPnl).add(btc().spotPnl(d("120000"))).doubleValue();
        assertEquals(0.4988 * 120_000 - 60_000, all, 300);
    }

    // ---- 匯出、匯入 ----

    @Test
    public void roundTripIsExact() {
        spot("60000", "3");
        Hedge a = ledger.openHedge(hedge(Hedge.Kind.COIN, "61234.5", "300", "0.7"));
        edit(ledger, a.id, null, d("80000"), d("-0.0123"), "備註");
        Hedge b = ledger.openHedge(hedge(Hedge.Kind.USDT, "60000", "3", "20000"));
        ledger.closeHedge(b.id, d("1"), d("70000"), T0 + 2 * HOUR, true);
        L other = new L();
        ImportReport r = other.ledger.importJson(ledger.exportJson(null));
        assertEquals(ledger.hedges(), other.ledger.hedges());
        assertEquals(ledger.trades(), other.ledger.trades());
        assertEquals(0, other.ledger.importJson(ledger.exportJson(null)).added);
        assertEquals(List.of(), r.uncovered);
    }

    /** 手機上已經賣掉現貨，再匯入舊檔：避險單進來就會超過現貨，要先說。 */
    @Test
    public void importSaysWhenHedgesEndUpWithoutSpot() {
        Trade t = spot("60000", "1");
        String before = ledger.exportJson(null);
        L phone = new L();
        phone.ledger.importJson(before);
        phone.ledger.close(t.id, d("60000"), T0 + HOUR, Trade.ExitReason.REBALANCE);
        ledger.openHedge(hedge(Hedge.Kind.USDT, "60000", "1", "20000"));
        ImportReport r = phone.ledger.previewImport(ledger.exportJson(null));
        assertEquals(List.of("BTCUSDT"), r.uncovered);
        assertTrue(LedgerWords.report(r, false).toString().contains("避險空單會比長期現貨多"));
    }

    @Test
    public void futureHedgeInAFileIsRejected() {
        spot("60000", "1");
        ledger.openHedge(hedge(Hedge.Kind.USDT, "60000", "1", "20000"));
        L early = new L();
        early.clock.now = T0 + HOUR / 2;
        rejects(Code.BAD_TIME, () -> early.ledger.importJson(ledger.exportJson(null)));
    }
}
