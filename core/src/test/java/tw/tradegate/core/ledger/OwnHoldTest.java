package tw.tradegate.core.ledger;

import static org.junit.Assert.*;
import static tw.tradegate.core.ledger.L.*;

import tw.tradegate.core.Keep;

import org.json.JSONObject;
import org.junit.Test;

import tw.tradegate.core.ledger.LedgerException.Code;
import tw.tradegate.rules.DrawdownLines;
import tw.tradegate.rules.Strategy;

/** 長期現貨標成「自己長抱，不照規則賣」（docs/hold.md）。 */
public class OwnHoldTest {
    private final L l = new L();
    private final Ledger ledger = l.ledger;

    private Trade buy(boolean own) {
        OpenRequest q = longTerm("BTCUSDT");
        q.qty = d("1");
        q.keep = own ? Keep.OWN : Keep.RULE;
        return ledger.open(q);
    }

    @Test
    public void onlyLongTermCanBeMarked() {
        OpenRequest q = mid("SOLUSDT");
        q.keep = Keep.OWN;
        assertFalse(ledger.open(q).own);
        String id = ledger.trades().get(0).id;
        rejects(Code.MARKET_NOT_ALLOWED, () -> ledger.describe(id, "", Keep.OWN, false));
        Trade t = buy(true);
        assertTrue(t.own && ledger.holdings().get(1).own);
        assertEquals("長期做多・現貨・自己長抱", LedgerWords.kind(t));
        ledger.close(t.id, d("100"), T0 + HOUR, Trade.ExitReason.MANUAL);
        rejects(Code.ALREADY_CLOSED, () -> ledger.describe(t.id, "賣掉之後不能改", Keep.RULE, false));
        assertEquals("整件事都不算數，備註也沒改", "", ledger.trade(t.id).note);
        assertEquals("只改備註可以", "好", ledger.describe(t.id, "好", null, false).note);
    }

    @Test
    public void oneLotOrTheWholeCoinCanBeChanged() {
        Trade a = buy(false), b = buy(false), sold = buy(false);
        OpenRequest q = longTerm("ETHUSDT");
        Trade eth = ledger.open(q);
        ledger.close(sold.id, d("100"), T0 + HOUR, Trade.ExitReason.MANUAL);
        ledger.describe(a.id, "核心", Keep.OWN, false);
        assertTrue(ledger.trade(a.id).own);
        assertFalse(ledger.trade(b.id).own);
        ledger.describe(a.id, "核心", Keep.OWN, true);
        assertTrue(ledger.trade(b.id).own);
        assertEquals("別筆的備註不動", "", ledger.trade(b.id).note);
        assertFalse("別的幣、賣掉的都不動", ledger.trade(eth.id).own || ledger.trade(sold.id).own);
        ledger.describe(a.id, "", Keep.RULE, false);
        assertFalse(ledger.trade(a.id).own);
        assertTrue(ledger.trade(b.id).own);
    }

    /** 沒照規則的賠錢不能讓規則停手，但一定要另外看得到。部分賣出也一樣。 */
    @Test
    public void ownSalesStayOutOfTheResultsButAreListed() {
        OpenRequest q = longTerm("BTCUSDT");
        q.qty = d("90");
        q.keep = Keep.OWN;
        Trade t = ledger.open(q);
        ledger.close(t.id, d("45"), d("20"), T0 + HOUR, Trade.ExitReason.MANUAL);
        ledger.close(t.id, d("20"), T0 + 2 * HOUR, Trade.ExitReason.MANUAL);
        Stats s = ledger.stats(Strategy.LONG_TERM, MAJORS, 0.005);
        assertEquals(DrawdownLines.Level.NORMAL, s.level);
        assertEquals(0, s.count);
        assertEquals(0, s.pnl.signum());
        assertEquals(2, s.ownCount);
        // 90 × (20 − 100) 再扣成本
        assertEquals(-7200 - 90 * 120 * 0.0013, s.ownPnl.doubleValue(), 1e-6);
        assertTrue(ledger.exportCsv().contains(",是\r\n"));

        L same = new L();
        q.keep = Keep.RULE;
        t = same.ledger.open(q);
        same.ledger.close(t.id, d("20"), T0 + HOUR, Trade.ExitReason.MANUAL);
        assertEquals(DrawdownLines.Level.STOP, same.ledger.stats(Strategy.LONG_TERM, MAJORS, 0.005).level);
    }

    /** 舊的 App 看不懂這個標記，會叫人賣掉；版本 2 它會說「請更新」。 */
    @Test
    public void fileKeepsTheMarkAndBlocksOldApps() throws Exception {
        Trade t = buy(false);
        assertEquals(1, new JSONObject(ledger.exportJson(null)).getInt("version"));
        assertFalse(ledger.exportJson(null).contains("keep"));
        ledger.describe(t.id, "", Keep.OWN, false);
        String file = ledger.exportJson(null);
        assertEquals(2, new JSONObject(file).getInt("version"));
        L other = new L();
        other.ledger.importJson(file);
        assertEquals(ledger.trades(), other.ledger.trades());
        other.ledger.describe(t.id, "", Keep.RULE, false);
        assertEquals("標記不一樣是衝突，不是一樣", 1, other.ledger.importJson(file).conflicts.size());
        assertFalse("保留手機上的", other.ledger.trade(t.id).own);
    }

    @Test
    public void markOnAnythingButLongTermIsABadFile() {
        ledger.open(mid("SOLUSDT"));
        String file = ledger.exportJson(null).replace("\"note\":\"\"", "\"note\":\"\",\"keep\":\"OWN\"");
        rejects(Code.BAD_FILE, () -> new L().ledger.importJson(file));
    }

    /** 幣本位避險賺到的幣：手上的全是自己長抱才跟著標，不然會叫人賣掉那一點點。 */
    @Test
    public void coinProfitFollowsWhatIsHeld() {
        for (boolean mixed : new boolean[] {false, true}) {
            L x = new L();
            OpenRequest q = longTerm("BTCUSDT");
            q.keep = Keep.OWN;
            x.ledger.open(q);
            q.keep = Keep.RULE;
            if (mixed) x.ledger.open(q);
            Hedge h = x.ledger.openHedge(HedgeLedgerTest.hedge(Hedge.Kind.COIN, "100", "5", "5"));
            x.ledger.closeHedge(h.id, null, d("80"), T0 + 2 * HOUR, false);
            Trade gained = x.ledger.trades().get(mixed ? 2 : 1);
            assertEquals("幣本位避險賺到的幣", gained.note);
            assertEquals(!mixed, gained.own);
        }
    }

    /** 三種都存得住；賺到的幣跟著手上的，其中一筆要提醒買就要提醒。 */
    @Test
    public void buyReminderIsKeptAndFollowed() {
        Trade a = buy(true), b = buy(true);
        ledger.describe(a.id, "", Keep.OWN_BUY, false);
        assertEquals(Keep.OWN, ledger.trade(b.id).keep);
        L other = new L();
        other.ledger.importJson(ledger.exportJson(null));
        assertEquals(ledger.trades(), other.ledger.trades());
        assertEquals(Keep.OWN_BUY, other.ledger.holdings().get(0).keep);
        other.ledger.describe(a.id, "", Keep.OWN, false);
        assertEquals("標記不一樣是衝突", 1, other.ledger.importJson(ledger.exportJson(null)).conflicts.size());
        Hedge h = ledger.openHedge(HedgeLedgerTest.hedge(Hedge.Kind.COIN, "100", "5", "1"));
        ledger.closeHedge(h.id, null, d("80"), T0 + 2 * HOUR, false);
        assertEquals(Keep.OWN_BUY, ledger.trades().get(2).keep);
        rejects(Code.BAD_FILE, () -> new L().ledger.importJson(ledger.exportJson(null).replace("OWN_BUY", "HUH")));
    }

    /** 兩種避險都有：押的幣只有平幣本位才拿得回來，USDT 本位的顆數不能算進去。照說的平完，真的夠押、夠抵。 */
    @Test
    public void closingAsToldFreesEnough() {
        OpenRequest q = longTerm("BTCUSDT");
        q.qty = d("5");
        ledger.open(q);
        ledger.openHedge(HedgeLedgerTest.hedge(Hedge.Kind.USDT, "100", "2", "200"));
        Hedge coin = ledger.openHedge(HedgeLedgerTest.hedge(Hedge.Kind.COIN, "100", "1", "4"));
        Exposure e = ledger.exposure("BTCUSDT");
        assertNull(e.closeFirst(d("5")));
        Exposure.Close c = e.closeFirst(d("3"));
        assertEquals("押的幣多 1 顆：只有平幣本位才有用", 0, c.usdt.signum());
        assertEquals("四分之一張，進位成整張", d("1"), c.contracts);
        assertTrue("全部賣就全部平", e.closeFirst(d("0")).all);
        assertFalse(c.all);
    }

    /** 照它說的真的平掉、真的賣掉：剩下的現貨抵得完，也夠押。現價和進場價差很多也一樣。 */
    @Test
    public void followingTheNumbersReallyWorks() {
        String[][] all = { // USDT 幾顆、幣本位幾張、押幾顆、賣掉後剩幾顆
                {"120", null, null, "100"}, {null, "90", "90", "40"}, {null, "90", "100", "70"}, {"30", "60", "70", "50"}, {"50", "20", "80", "60"},
                {null, "90", "50", "60"}, {"30", "90", "50", "40"}};
        for (String[] x : all) {
            L l = new L();
            OpenRequest q = longTerm("BTCUSDT");
            q.qty = d("150");
            Trade t = l.ledger.open(q);
            Hedge u = x[0] == null ? null : l.ledger.openHedge(HedgeLedgerTest.hedge(Hedge.Kind.USDT, "100", x[0], "9000"));
            Hedge c = x[1] == null ? null : l.ledger.openHedge(HedgeLedgerTest.hedge(Hedge.Kind.COIN, "100", x[1], x[2]));
            Exposure.Close now = l.ledger.exposure("BTCUSDT").closeFirst(d(x[3]));
            if (now.usdt.signum() > 0) l.ledger.closeHedge(u.id, now.usdt, d("60"), T0 + 2 * HOUR, false);
            if (now.contracts.signum() > 0) l.ledger.closeHedge(c.id, now.contracts, d("60"), T0 + 2 * HOUR, false);
            l.ledger.close(t.id, d("150").subtract(d(x[3])), d("60"), T0 + 3 * HOUR, Trade.ExitReason.REBALANCE);
            Exposure e = l.ledger.exposure("BTCUSDT");
            assertEquals(0, e.uncovered().signum());
            double most = e.hedged.max(e.pledged).doubleValue(), left = Double.parseDouble(x[3]);
            assertTrue("不夠：" + most, most <= left * 1.005);
            assertTrue("平過頭：" + most, most > left - 2);
        }
    }

    /** 幣本位避險賠錢：先扣照規則的，自己長抱的不會越平越少，照第一次說的平一次就夠。 */
    @Test
    public void coinLossComesOutOfTheRuleLotsFirst() {
        OpenRequest q = longTerm("BTCUSDT");
        q.qty = d("100");
        q.keep = Keep.OWN;
        Trade core = ledger.open(q);
        q.keep = Keep.RULE;
        q.openedAt = core.openedAt + 1;
        Trade rule = ledger.open(q);
        Hedge h = ledger.openHedge(HedgeLedgerTest.hedge(Hedge.Kind.COIN, "80", "160", "200"));
        Exposure.Close c = ledger.exposure("BTCUSDT").closeFirst(d("100"));
        ledger.closeHedge(h.id, c.contracts, d("100"), T0 + 2 * HOUR, false);
        assertEquals(d("100"), ledger.trade(core.id).qty);
        assertTrue(ledger.trade(rule.id).qty.compareTo(d("100")) < 0);
        assertNull("不用再平一次", ledger.exposure("BTCUSDT").closeFirst(d("100")));
    }

    // ---- 匯入後同一種避險有兩筆 ----

    /** 照畫面教的做：先刪一筆，再把剩下的改成合計，不會留下「超過現貨」。 */
    @Test
    public void mergingAsToldLeavesNoMark() {
        buy(true);
        Hedge h = ledger.openHedge(HedgeLedgerTest.hedge(Hedge.Kind.USDT, "100", "0.5", "50"));
        String file = ledger.exportJson(null);
        ledger.deleteHedge(h.id);
        Hedge mine = ledger.openHedge(HedgeLedgerTest.hedge(Hedge.Kind.USDT, "100", "0.4", "40"));
        ledger.importJson(file);
        ledger.deleteHedge(h.id);
        Ledger.HedgeEdit e = new Ledger.HedgeEdit();
        e.size = d("0.9");
        e.margin = d("90");
        assertFalse(ledger.editHedge(mine.id, e).beyondSpot);
        assertNull(ledger.exposure("BTCUSDT").doubled());
    }

    @Test
    public void importedDuplicateHedgeIsNamedUntilItIsFixed() {
        buy(true);
        Hedge h = ledger.openHedge(HedgeLedgerTest.hedge(Hedge.Kind.USDT, "100", "0.5", "50"));
        String backup = ledger.exportJson(null);
        assertEquals("匯到空的手機只有一筆，不能亂警告", java.util.List.of(), new L().ledger.previewImport(backup).doubled);
        ledger.deleteHedge(h.id);
        Hedge again = ledger.openHedge(HedgeLedgerTest.hedge(Hedge.Kind.USDT, "100", "0.4", "50"));
        ImportReport r = ledger.previewImport(backup);
        assertEquals(java.util.List.of("BTCUSDT"), r.doubled);
        assertTrue(LedgerWords.report(r, false).toString().contains("BTC 同一種避險空單會有兩筆"));
        ledger.importJson(backup);
        assertEquals(Hedge.Kind.USDT, ledger.exposure("BTCUSDT").doubled());
        assertEquals("已經有的不再說一次", java.util.List.of(), ledger.previewImport(backup).doubled);
        ledger.deleteHedge(again.id);
        assertNull(ledger.exposure("BTCUSDT").doubled());
        ledger.openHedge(HedgeLedgerTest.hedge(Hedge.Kind.COIN, "100", "1", "0.5"));
        assertNull("兩種合約各一筆是正常的", ledger.exposure("BTCUSDT").doubled());
    }
}
