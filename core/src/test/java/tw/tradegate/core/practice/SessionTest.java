package tw.tradegate.core.practice;

import static org.junit.Assert.*;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;

import org.junit.Test;

import tw.tradegate.rules.Bar;
import tw.tradegate.rules.Direction;
import tw.tradegate.rules.Market;
import tw.tradegate.rules.MidTerm;
import tw.tradegate.rules.MidTermReplay;
import tw.tradegate.rules.MidTermReplay.Exit;
import tw.tradegate.rules.RuleConfig;

public class SessionTest {
    private static Reveal play(Session s) {
        while (!s.finished()) s.step();
        return s.reveal();
    }

    private static void assertSame(String where, MidTermReplay.Trade e, Reveal r, Reveal.Trade a) {
        assertEquals(where, e.dir, a.direction);
        assertEquals(where, e.entryTime, r.decisionTime);
        assertEquals(where, e.entryPrice, a.entry, 0);
        assertEquals(where, e.initialStop, a.initialStop, 0);
        assertEquals(where, e.stop, a.finalStop, 0);
        assertEquals(where, e.exit, a.exit);
        if (e.exit == Exit.OPEN) return;
        assertEquals(where, e.exitTime, a.exitTime);
        assertEquals(where, e.exitPrice, a.exitPrice, 0);
        assertEquals(where, e.exitTime, r.lastTime);
    }

    /** 8 個幣固定歷史裡的每一筆：練習播出來的進出場和 MidTermReplay、獨立算的 CSV 完全相同。 */
    @Test
    public void everyFixtureTradeMatchesReplay() {
        List<String[]> csv = P.csv("midterm-trades.csv");
        int k = 0;
        for (String symbol : RuleConfig.TESTED) {
            List<Bar> bars = P.fixture(symbol);
            for (MidTermReplay.Trade e : MidTermReplay.run(bars, Market.isMajor(symbol))) {
                int t = (int) ((e.entryTime - bars.get(0).openTime) / P.DAY);
                Session s = new Session(symbol, bars, t);
                Verdict v = s.answer(Choice.of(e.dir));
                String where = symbol + " #" + k;
                assertTrue(where, v.matched && v.signalQuestion);
                Reveal r = play(s);
                assertSame(where, e, r, r.rules);
                assertSame(where, e, r, r.yours);
                String[] c = csv.get(k++);
                assertEquals(where, c[2], LocalDate.ofEpochDay(r.decisionTime / P.DAY).toString());
                if (e.exit != Exit.OPEN) {
                    assertEquals(where, c[4], LocalDate.ofInstant(
                            java.time.Instant.ofEpochMilli(r.rules.exitTime), ZoneOffset.UTC).toString());
                }
            }
        }
        assertEquals(csv.size(), k);
    }

    /** 不只實際進場的那幾天：任何一個訊號日開始播，都和從那天開始重跑的 MidTermReplay 相同。 */
    @Test
    public void everySignalDayMatchesReplayStartedThatDay() {
        int n = 0;
        for (String symbol : RuleConfig.TESTED) {
            List<Bar> bars = P.fixture(symbol);
            for (int t = 199; t < bars.size() - 1; t++) {
                Session s = new Session(symbol, bars, t);
                Verdict v = s.answer(Choice.NONE);
                if (!v.signalQuestion) continue;
                Reveal r = play(s);
                assertNull(r.yours);
                // 前面只留 199 根，MidTermReplay 最早能進場的就是 t；多給一根，證明出場後不會再變
                int end = Math.min(bars.size(), t + s.day() + 2);
                List<MidTermReplay.Trade> e = MidTermReplay.run(bars.subList(t - 199, end), Market.isMajor(symbol));
                assertSame(symbol + " " + t, e.get(0), r, r.rules);
                n++;
            }
        }
        assertTrue("signal days " + n, n > 1000);
    }

    /** 同一天最多一個方向掛得出止損；規則有開時，使用者能播的一定是同一筆。 */
    @Test
    public void atMostOneDirectionIsPlayable() {
        for (String symbol : RuleConfig.TESTED) {
            List<Bar> bars = P.fixture(symbol);
            for (int t = 200; t < bars.size() - 30; t += 3) {
                Verdict l = new Session(symbol, bars, t).answer(Choice.LONG);
                Verdict s = new Session(symbol, bars, t).answer(Choice.SHORT);
                assertFalse(l.play == Verdict.Play.OK && s.play == Verdict.Play.OK);
                if (l.rule != Choice.NONE) assertEquals(l.rule, l.playing);
                if (l.rule != Choice.NONE) assertEquals(l.rule, s.playing);
            }
        }
    }

    // ── 作答 ──

    @Test
    public void reasonsCarryNormalisedNumbers() {
        // 真實價格是 100 的 7 倍，換算後仍以 100 起算
        double[] c = new double[222];
        java.util.Arrays.fill(c, 700);
        c[220] = 770;
        c[221] = 756;
        Verdict v = new Session("BTCUSDT", P.daily(c), 220).answer(Choice.LONG);
        assertTrue(v.matched);
        assertEquals(Choice.LONG, v.rule);
        assertEquals(Choice.LONG, v.playing);
        assertEquals(110, v.entry, 1e-9);
        assertEquals(105, v.stop, 1e-9);
        assertEquals(3, v.reasons.size());
        assertEquals(Reason.Code.ABOVE_SMA, v.reasons.get(0).code);
        assertEquals(110, v.reasons.get(0).value, 1e-9);
        assertEquals(100.05, v.reasons.get(0).limit, 1e-9);
        assertEquals(Reason.Code.AT_20D_HIGH, v.reasons.get(1).code);
        assertEquals(Reason.Code.STOP_DISTANCE_OK, v.reasons.get(2).code);
        assertEquals(5.0 / 110, v.reasons.get(2).value, 1e-9);
        assertEquals(0.005, v.reasons.get(2).limit, 0);
    }

    @Test
    public void altShortDayIsNoOpenWithItsOwnReason() {
        List<Bar> bars = P.scene(90, 88, 96);
        Session s = new Session("SOLUSDT", bars, 220);
        assertEquals(Category.ALT, s.question().category);
        Verdict v = s.answer(Choice.NONE);
        assertTrue(v.matched);
        assertFalse(v.signalQuestion);
        assertEquals(Reason.Code.ALT_NOT_SHORTED, v.reasons.get(v.reasons.size() - 1).code);
        assertTrue(s.finished());
        assertNull(s.reveal().rules);
        assertNull(s.reveal().yours);

        // 硬要做空：不符合規則，但止損有效，照樣播放；規則沒有開
        s = new Session("SOLUSDT", bars, 220);
        v = s.answer(Choice.SHORT);
        assertFalse(v.matched);
        assertEquals(Verdict.Play.OK, v.play);
        Reveal r = play(s);
        assertNull(r.rules);
        assertEquals(Direction.SHORT, r.yours.direction);
        // 第 221 天止損移到（100＋88）÷2＝94，第 222 天碰到，以 94 出場
        assertEquals(94, r.yours.exitPrice, 0);
        assertEquals(RuleConfig.FUTURES_COST, r.yours.cost, 0);

        // 同一天同樣走勢，主流幣就是做空訊號
        assertEquals(Choice.SHORT, new Session("BTCUSDT", bars, 220).answer(Choice.SHORT).rule);
    }

    @Test
    public void tooTightDayIsNoOpen() {
        List<Bar> bars = P.scene(100.5, 101);
        Session s = new Session("BTCUSDT", bars, 220);
        Verdict v = s.answer(Choice.LONG);
        assertFalse(v.matched);
        assertFalse(v.signalQuestion);
        assertEquals(Reason.Code.STOP_TOO_CLOSE, v.reasons.get(2).code);
        assertEquals(Verdict.Play.STOP_TOO_CLOSE, v.play);
        assertEquals(Choice.NONE, v.playing);
        assertTrue(s.finished());
        assertNull(s.reveal().yours);
    }

    /** 選反方向：止損掛不出去，改播規則那一筆，但不算是使用者開的。 */
    @Test
    public void wrongSidePlaysTheRuleTradeOnly() {
        Session s = new Session("BTCUSDT", P.scene(110, 104), 220);
        Verdict v = s.answer(Choice.SHORT);
        assertFalse(v.matched);
        assertEquals(Verdict.Play.STOP_WRONG_SIDE, v.play);
        assertEquals(Choice.LONG, v.playing);
        Reveal r = play(s);
        assertNull(r.yours);
        assertEquals(Exit.STOP, r.rules.exit);
    }

    /** 規則說不開、但止損有效：照使用者選的播。 */
    @Test
    public void playsAgainstTheRules() {
        // 第 221 天收 108，不是 20 日新高，止損（110＋100）÷2＝105
        Session s = new Session("BTCUSDT", P.scene(110, 108, 109), 221);
        Verdict v = s.answer(Choice.LONG);
        assertFalse(v.matched);
        assertEquals(Reason.Code.NOT_AT_20D_HIGH, v.reasons.get(1).code);
        assertEquals(Choice.LONG, v.playing);
        Reveal r = play(s);
        assertNull(r.rules);
        assertEquals(Exit.OPEN, r.yours.exit);
        assertEquals(109, r.yours.exitPrice, 0);
        // 走 1、風險 3，再扣現貨成本
        assertEquals((1 / 108.0 - RuleConfig.SPOT_COST) / (3 / 108.0), r.yours.netR, 1e-12);
    }

    // ── 播放 ──

    @Test
    public void stepsRevealOneBarAndTrailOnlyInFavour() {
        Session s = new Session("BTCUSDT", P.scene(110, 120, 118, 109), 220);
        s.answer(Choice.LONG);
        Step a = s.step();
        assertEquals(1, a.candle.day);
        assertEquals(105, a.stopBefore, 1e-9);
        assertEquals(110, a.stopAfter, 1e-9);
        assertFalse(a.stopHit);
        assertTrue(Double.isNaN(a.exitPrice));
        assertEquals(110, s.step().stopAfter, 1e-9);
        Step c = s.step();
        assertTrue(c.stopHit);
        assertFalse(c.gapped);
        assertEquals(110, c.exitPrice, 1e-9);
        assertTrue(s.finished());
        assertEquals(3, s.steps().size());
        assertEquals((0 - RuleConfig.SPOT_COST) / (5 / 110.0), s.reveal().yours.netR, 1e-12);
    }

    @Test
    public void gapFillsAtOpen() {
        List<Bar> bars = P.scene(110, 101);
        P.range(bars, 221, 103, 103, 101);
        Session s = new Session("BTCUSDT", bars, 220);
        s.answer(Choice.LONG);
        Step x = s.step();
        assertTrue(x.stopHit && x.gapped);
        assertEquals(103, x.exitPrice, 1e-9);
    }

    @Test
    public void saysWhenTheTrailedStopHasPassedThePrice() {
        double[] tail = new double[30];
        java.util.Arrays.fill(tail, 112);
        tail[0] = 110;
        Session s = new Session("BTCUSDT", P.scene(tail), 220);
        s.answer(Choice.LONG);
        Step x = null;
        for (int i = 0; i < 20; i++) {
            assertTrue(x == null || !x.stopPassed);
            x = s.step();
        }
        assertTrue(x.stopPassed);
        assertTrue(s.step().stopHit);
    }

    @Test
    public void orderIsEnforced() {
        Session s = new Session("BTCUSDT", P.scene(110, 111), 220);
        assertThrows(IllegalStateException.class, s::step);
        assertThrows(IllegalStateException.class, s::reveal);
        assertFalse(s.finished());
        s.answer(Choice.LONG);
        assertThrows(IllegalStateException.class, () -> s.answer(Choice.NONE));
        assertThrows(IllegalStateException.class, s::reveal);
        s.step();
        assertTrue(s.finished());
        assertThrows(IllegalStateException.class, s::step);
        assertEquals("BTCUSDT", s.reveal().symbol);
    }

    @Test
    public void questionShowsVisibleHistoryOnly() {
        List<Bar> bars = P.fixture("ETHUSDT");
        int t = 230;
        Question q = new Session("ETHUSDT", bars, t).question();
        assertEquals(121, q.candles.size());
        assertEquals(100, q.candles.get(0).close, 0);
        assertEquals(-120, q.candles.get(0).day);
        assertEquals(0, q.candles.get(120).day);
        double k = 100 / bars.get(t - 120).close;
        for (int i = 0; i < 121; i++) {
            Candle c = q.candles.get(i);
            int at = t - 120 + i;
            MidTerm.Reading r = MidTerm.read(bars.subList(0, at + 1));
            assertEquals(bars.get(at).high * k, c.high, 1e-9);
            assertEquals(at < 199, Double.isNaN(c.sma200));
            if (at < 199) continue;
            assertEquals(r.sma200 * k, c.sma200, 1e-9);
            assertEquals(r.high20 * k, c.high20, 1e-9);
            assertEquals(r.low20 * k, c.low20, 1e-9);
        }
    }
}
