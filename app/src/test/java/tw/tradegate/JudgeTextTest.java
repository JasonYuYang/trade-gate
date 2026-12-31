package tw.tradegate;

import static org.junit.Assert.*;

import org.junit.Test;
import tw.tradegate.core.board.Words;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import tw.tradegate.core.board.Board;
import tw.tradegate.core.board.Plan;

import java.time.ZoneId;
import java.util.List;

/** 資料走真的讀取流程（要解析 JSON，所以用 Robolectric）。 */
@RunWith(RobolectricTestRunner.class)
public class JudgeTextTest {
    private static final ZoneId TAIPEI = ZoneId.of("Asia/Taipei");
    private final FakeMarket m = new FakeMarket();

    private JudgeText.Order mid(String symbol) {
        Board.Row r = m.row(symbol);
        return order(r, r.mid);
    }

    private JudgeText.Order order(Board.Row r, Plan p) {
        return JudgeText.order(r, p, m.app.settings.equity(), m.app.settings.risk(), m.app.settings.rewardRisk(), m.now, TAIPEI);
    }

    private static String value(JudgeText.Order o, String name) {
        return value(o.lines(), name);
    }

    private static String value(List<JudgeText.Line> lines, String name) {
        for (JudgeText.Line l : lines) if (l.name().startsWith(name)) return l.value();
        return null;
    }

    @Test public void spotShowsNoFuturesNumbers() {
        m.trend.put("SOLUSDT", 1);
        m.app.settings.setEquity(10_000.0);
        m.refresh();
        JudgeText.Order o = mid("SOLUSDT");
        assertNull(o.none());
        assertEquals("現貨", value(o, "市場"));
        for (String s : new String[] {"槓桿", "逐倉保證金", "強平價"}) assertNull(s, value(o, s));
        Plan p = m.row("SOLUSDT").mid;
        double stop = p.slot.candidate.stop;
        assertEquals(tw.tradegate.core.board.Words.price(124 + 2 * (124 - stop)), value(o, "目標價"));
        assertTrue(o.notes().toString(), o.notes().isEmpty());
        assertTrue(value(o, "現價（08:02"), value(o, "現價（08:02") != null);
    }

    @Test public void futuresNumbersAreLabelledEstimates() {
        m.trend.put("BTCUSDT", -1);
        m.app.settings.setEquity(10_000.0);
        m.refresh();
        JudgeText.Order o = mid("BTCUSDT");
        assertEquals("USDⓈ-M 永續，逐倉", value(o, "市場"));
        assertEquals("做空", value(o, "方向"));
        for (String s : new String[] {"槓桿（估算）", "逐倉保證金（估算）", "強平價（估算）", "碰到止損約虧（估算，含成本）"}) {
            assertNotNull(s, value(o, s));
        }
    }

    @Test public void noNumbersWithoutAReason() {
        m.trend.put("SOLUSDT", 1);
        m.trend.put("XRPUSDT", -1);
        m.trend.put("BTCUSDT", -1);
        m.history.put("SUIUSDT", 150);
        m.futuresBlocked = true;
        m.refresh();
        assertTrue(mid("SOLUSDT").none().contains("還沒填總資金"));
        assertTrue(mid("XRPUSDT").none().contains("沒有可以做的訊號"));
        assertTrue(mid("BNBUSDT").none().contains("沒有可以做的訊號"));
        assertTrue(mid("SUIUSDT").none().contains("資料不足"));
        assertTrue(mid("BTCUSDT").none().contains("合約價格未取得"));
        for (String s : new String[] {"SOLUSDT", "XRPUSDT", "BNBUSDT", "SUIUSDT", "BTCUSDT"}) assertTrue(mid(s).lines().isEmpty());
        // 不開的時候也不給數字
        m.app.settings.setEquity(10_000.0);
        m.app.settings.setRisk(0.03);
        assertTrue(mid("SOLUSDT").none().contains("不開"));
    }

    @Test public void tooLittleMoneySaysHowMuch() {
        m.trend.put("BTCUSDT", -1);
        m.app.settings.setEquity(300.0);
        m.refresh();
        JudgeText.Order o = mid("BTCUSDT");
        assertEquals("資金不足，跳過", o.none());
        assertEquals(1, o.lines().size());
        double need = m.row("BTCUSDT").mid.slot.size.requiredCapital;
        assertTrue(need > 300);
        assertEquals(tw.tradegate.core.board.Words.usdt(need) + " USDT", o.lines().get(0).value());
        // 照它說的填，就真的下得了
        m.app.settings.setEquity(need);
        assertNull(mid("BTCUSDT").none());
    }

    @Test public void reductionsAreVisible() {
        m.trend.put("SOLUSDT", 1);
        m.trend.put("BNBUSDT", 1);
        m.trend.put("SUIUSDT", 1);
        m.app.settings.setEquity(10_000.0);
        m.app.settings.setRisk(0.02);
        m.refresh();
        String capped = mid("SOLUSDT").notes().toString();
        double d = m.row("SOLUSDT").mid.slot.size.stopDist;
        assertEquals(d + " " + capped, 0.02 / (d + 0.0026) > 0.5, capped.contains("0.5 倍"));
        // 第二、三筆前面已經用掉現金
        m.app.settings.setRisk(0.0066);
        String text = "";
        for (String s : new String[] {"SOLUSDT", "BNBUSDT", "SUIUSDT"}) {
            JudgeText.Order o = mid(s);
            Plan p = m.row(s).mid;
            double want = 10_000 * 0.0066 / (p.slot.size.stopDist + 0.0026), got = p.slot.size.notional;
            assertEquals(s, want - got > want * 0.01, o.notes().toString().contains("數量已縮小"));
            text += o.notes();
        }
        assertFalse(text, text.contains("合約"));
    }

    @Test public void indicatorsNeverInventFunding() {
        m.futuresBlocked = true;
        m.refresh();
        assertEquals("未取得", value(JudgeText.indicators(m.row("BTCUSDT"), m.now), "7 日平均資金費率"));
        assertTrue(value(JudgeText.times(m.row("BTCUSDT"), m.now, TAIPEI), "資金費率讀取").contains("所在地區不能讀"));
        assertTrue(value(JudgeText.indicators(m.row("SOLUSDT"), m.now), "7 日平均資金費率").contains("不適用"));
        // 0.0096% 不能進位成門檻的 0.01%
        assertEquals("0.0096%", JudgeText.funding(0.000096));
        assertEquals("-0.0010%", JudgeText.funding(-0.00001));
        FakeMarket few = new FakeMarket();
        few.history.put("SUIUSDT", 150);
        few.refresh();
        assertEquals("天數不夠", value(JudgeText.indicators(few.row("SUIUSDT"), few.now), "200 日均線"));
        FakeMarket empty = new FakeMarket();
        assertEquals("未取得", value(JudgeText.indicators(empty.row("BTCUSDT"), empty.now), "200 日均線"));
    }

    @Test public void longTermExplainsItself() {
        m.trend.put("BTCUSDT", 1);
        m.refresh();
        assertTrue(JudgeText.longReasons(m.row("BTCUSDT"), null).toString().contains("還沒填總資金"));
        m.app.settings.setEquity(10_000.0);
        assertEquals("低於目標，可調整", JudgeText.longVerdict(m.row("BTCUSDT")));
        assertTrue(JudgeText.longReasons(m.row("BTCUSDT"), 10_000.0).get(0).contains("20 日持有"));
    }

    /** 首頁那句只看中期和短期；長期可以買或要賣時，不能只看到「沒有可以開的單」。 */
    @Test public void homeAlsoSaysWhatLongTermNeeds() {
        m.trend.put("BTCUSDT", 1);
        m.trend.put("ETHUSDT", -1);
        m.refresh();
        assertNull("沒填總資金，不能說可以買", Words.longTermToday(m.app.board()));
        m.app.settings.setEquity(10_000.0);
        assertEquals("長期（現貨）：BTC 低於目標，可以買", Words.longTermToday(m.app.board()));
        m.now += 2 * 86_400_000L;
        assertNull("資料不是今天的，不能說可以買", Words.longTermToday(m.app.board()));
    }

    /** docs/hedge.md 驗收 1：套牢的長期現貨不擋訊號空單，首頁、清單、小工具說的一樣，記下去沒有違規。 */
    @Test public void longTermSpotDoesNotHideAShortSignal() {
        m.trend.put("BTCUSDT", -1);
        m.app.settings.setEquity(100_000.0);
        m.refresh();
        tw.tradegate.core.ledger.OpenRequest q = new tw.tradegate.core.ledger.OpenRequest();
        q.symbol = "BTCUSDT";
        q.strategy = tw.tradegate.rules.Strategy.LONG_TERM;
        q.direction = tw.tradegate.rules.Direction.LONG;
        q.entry = new java.math.BigDecimal("120000");
        q.qty = new java.math.BigDecimal("0.9");
        q.equity = new java.math.BigDecimal("200000");
        q.openedAt = m.now - 1000;
        m.app.ledger().open(q);
        Board b = m.app.board();
        Board.Row r = m.row("BTCUSDT");
        assertEquals(Plan.Verdict.OPEN, r.mid.verdict);
        assertEquals("有 1 個幣可以開單", Words.today(b));
        assertTrue(Words.counts(b), Words.counts(b).startsWith("可開 1・持倉 1"));
        assertEquals("可開空", Tile.of(r, true).pill());
        assertTrue(Tile.of(r, true).lines().toString(), Tile.of(r, true).lines().toString().contains("長期目標 0%，要賣出"));
        assertEquals("可開空", Face.tight(r, true).get(1).text());
        assertNull("資金夠：現貨用現價算", mid("BTCUSDT").none());
        tw.tradegate.core.ledger.TradeForm f = tw.tradegate.core.ledger.TradeForm.from(r, tw.tradegate.rules.Strategy.MID, m.app.settings);
        java.util.Map<String, Double> prices = java.util.Map.of("BTCUSDT", r.coin.price.value);
        tw.tradegate.core.ledger.OpenRequest s = f.check(m.now, List.of("BTCUSDT"), f.filters(r.coin), m.app.ledger().account(null, prices)).request;
        s.prices = prices;
        assertEquals(List.of(), m.app.ledger().open(s).violations);
        assertEquals("這個幣已經有空單，就不再叫人開", 0, m.app.board().openCount());
    }

    private void hedge(String entry, String size, String margin, String above) {
        tw.tradegate.core.ledger.HedgeRequest h = new tw.tradegate.core.ledger.HedgeRequest();
        h.symbol = "BTCUSDT";
        h.kind = tw.tradegate.core.ledger.Hedge.Kind.USDT;
        h.entry = new java.math.BigDecimal(entry);
        h.size = new java.math.BigDecimal(size);
        h.margin = new java.math.BigDecimal(margin);
        h.closeAbove = above == null ? null : new java.math.BigDecimal(above);
        h.openedAt = m.now - 1000;
        m.app.ledger().openHedge(h);
    }

    private tw.tradegate.core.ledger.OpenRequest request(tw.tradegate.rules.Strategy s, tw.tradegate.rules.Direction d,
                                                         String entry, String stop, String qty) {
        tw.tradegate.core.ledger.OpenRequest q = new tw.tradegate.core.ledger.OpenRequest();
        q.symbol = "BTCUSDT";
        q.strategy = s;
        q.direction = d;
        q.entry = new java.math.BigDecimal(entry);
        q.stop = stop == null ? null : new java.math.BigDecimal(stop);
        q.qty = new java.math.BigDecimal(qty);
        q.equity = new java.math.BigDecimal("1000000");
        q.risk = 0.005;
        q.rewardRisk = 3.0;
        q.openedAt = m.now - 2 * 86_400_000L;
        return q;
    }

    private static String say(List<Face.Piece> all) {
        StringBuilder b = new StringBuilder();
        for (Face.Piece p : all) b.append(p.text()).append('|');
        return b.toString();
    }

    /** 碰到止損和避險要處理常常同時發生，小工具兩件都要說。 */
    @Test public void widgetsSayBothTheStopAndTheHedge() {
        m.refresh();
        m.app.ledger().open(request(tw.tradegate.rules.Strategy.LONG_TERM, tw.tradegate.rules.Direction.LONG, "90000", null, "2"));
        hedge("80000", "1", "40000", "86000");
        m.app.ledger().open(request(tw.tradegate.rules.Strategy.MID, tw.tradegate.rules.Direction.SHORT, "80000", "85000", "0.5"));
        Board.Row r = m.row("BTCUSDT");
        assertTrue(say(Face.brief(r)), say(Face.brief(r)).contains("照計畫該收掉避險空單") && say(Face.brief(r)).contains("止損 85,000"));
        assertTrue(say(Face.tight(r, true)), say(Face.tight(r, true)).contains("止損和避險要處理"));
    }

    /** 全倉時訊號空單和避險是同一個倉位：併起來的強平價到了，首頁和存之前都要說。 */
    @Test public void mergedLiquidationIsWarnedEverywhere() {
        m.refresh();
        m.app.ledger().open(request(tw.tradegate.rules.Strategy.LONG_TERM, tw.tradegate.rules.Direction.LONG, "90000", null, "2"));
        hedge("80000", "1", "10000", null);
        assertEquals("避險空單 1 顆", Words.hedge(m.row("BTCUSDT")));
        m.app.ledger().open(request(tw.tradegate.rules.Strategy.MID, tw.tradegate.rules.Direction.SHORT, "80000", "95000", "1"));
        // 單獨看 89,552；併起來 (80,000 × 2 + 10,000) ÷ 2.01 = 84,577，現價 87,000
        assertTrue(Words.hedge(m.row("BTCUSDT")).startsWith("如果是全倉"));
        assertTrue(m.row("BTCUSDT").needsAction());
        String all = HedgeText.outcome(m.app.ledger().exposure("BTCUSDT"), tw.tradegate.core.ledger.Hedge.Kind.USDT,
                new java.math.BigDecimal("87000"), true).toString();
        assertTrue(all, all.contains("強平價約 84,577，現價已經超過了"));
    }

    /** 首頁說「有 1 個幣可以開單」，清單和小工具就要找得到是哪個，並說先處理哪一件。 */
    @Test public void openSignalIsNamedEvenWhenTheHedgeNeedsWork() {
        m.trend.put("BTCUSDT", -1);
        m.app.settings.setEquity(1_000_000.0);
        m.refresh();
        m.app.ledger().open(request(tw.tradegate.rules.Strategy.LONG_TERM, tw.tradegate.rules.Direction.LONG, "90000", null, "2"));
        hedge("80000", "0.5", "40000", "86000");
        Board b = m.app.board();
        Board.Row r = m.row("BTCUSDT");
        assertEquals("有 1 個幣可以開單", Words.today(b));
        String want = "今天另有訊號：可開空。先處理好避險空單再看";
        assertEquals("要處理", Tile.of(r, true).pill());
        assertTrue(Tile.of(r, true).lines().toString().contains(want));
        assertTrue(say(Face.brief(r)).contains(want));
    }

    /** 有長期現貨時，做空訊號「無法判斷」也不能被「持倉」蓋掉。 */
    @Test public void unknownShortIsNotHiddenByLongTermSpot() {
        m.trend.put("BTCUSDT", -1);
        m.app.settings.setEquity(1_000_000.0);
        m.futuresBlocked = true;
        m.refresh();
        assertEquals("無法判斷", Tile.of(m.row("BTCUSDT"), true).pill());
        m.app.ledger().open(request(tw.tradegate.rules.Strategy.LONG_TERM, tw.tradegate.rules.Direction.LONG, "90000", null, "2"));
        assertEquals("無法判斷", Tile.of(m.row("BTCUSDT"), true).pill());
        assertTrue(Words.counts(m.app.board()), Words.counts(m.app.board()).contains("無法判斷 1"));
    }

    @Test public void longTermSaysWhenToSell() {
        m.trend.put("BTCUSDT", 1);
        m.trend.put("ETHUSDT", -1);
        m.refresh();
        tw.tradegate.rules.LongTerm.Reading l = m.row("BTCUSDT").check.longTerm;
        String all = JudgeText.longReasons(m.row("BTCUSDT"), 10_000.0).toString();
        assertTrue(all, all.contains("下一根日線收盤低於 " + Words.price(l.sellBelow) + " 就全部賣出"));
        assertTrue(all, all.contains("低於 " + Words.price(l.reduceBelow) + " 先減少"));
        assertFalse(JudgeText.longReasons(m.row("ETHUSDT"), 10_000.0).toString().contains("就全部賣出"));
    }

    @Test public void plainWordsMatchTheRules() {
        m.trend.put("SOLUSDT", 1);
        m.refresh();
        Board b = m.app.board();
        assertEquals("有 1 個幣可以開單", Words.today(b));
        assertEquals("目前沒有持倉", Words.openRiskFull(b));
        assertEquals("山寨幣不做空，不能說在等跌破", List.of("價格在 200 日均線之下，不做多"),
                Words.explain(m.row("BNBUSDT"), m.row("BNBUSDT").mid));
        assertTrue(Words.explain(m.row("BTCUSDT"), m.row("BTCUSDT").mid).get(0).endsWith("也不做空"));
        assertTrue(Words.explain(m.row("BTCUSDT"), m.row("BTCUSDT").shortTerm).get(0).contains("只能做空"));
    }
}
