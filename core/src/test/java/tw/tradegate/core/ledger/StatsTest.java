package tw.tradegate.core.ledger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static tw.tradegate.core.ledger.L.HOUR;
import static tw.tradegate.core.ledger.L.MAJORS;
import static tw.tradegate.core.ledger.L.T0;
import static tw.tradegate.core.ledger.L.WIDE;
import static tw.tradegate.core.ledger.L.closed;
import static tw.tradegate.core.ledger.L.d;
import static tw.tradegate.core.ledger.L.longTerm;
import static tw.tradegate.core.ledger.L.mid;
import static tw.tradegate.core.ledger.L.rejects;
import static tw.tradegate.core.ledger.L.shortBtc;

import org.junit.Test;

import tw.tradegate.core.ledger.LedgerException.Code;
import tw.tradegate.rules.DrawdownLines.Level;
import tw.tradegate.rules.Strategy;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;

public class StatsTest {
    private static Stats of(Strategy s, Collection<String> watch, String... pnls) {
        List<Trade> ts = new ArrayList<>();
        for (int i = 0; i < pnls.length; i++) ts.add(closed(s, i, pnls[i], "10000"));
        // 順序看出場時間，不看記錄的順序
        Collections.reverse(ts);
        return new Stats(s, ts, List.of(), watch, 0.005);
    }

    private static String[] repeat(int n, String pnl, String... then) {
        List<String> out = new ArrayList<>(Collections.nCopies(n, pnl));
        out.addAll(List.of(then));
        return out.toArray(new String[0]);
    }

    @Test
    public void drawdownExactlyAtTheLineCounts() {
        assertEquals(Level.NORMAL, of(Strategy.MID, WIDE, "-1299.99").level);
        assertEquals(Level.HALF, of(Strategy.MID, WIDE, "-1300").level);
        assertEquals(Level.HALF, of(Strategy.MID, WIDE, "-2199.99").level);
        assertEquals(Level.STOP, of(Strategy.MID, WIDE, "-2200").level);
        assertEquals(Level.NORMAL, of(Strategy.MID, MAJORS, "-649.99").level);
        assertEquals(Level.HALF, of(Strategy.MID, MAJORS, "-650").level);
        assertEquals(Level.HALF, of(Strategy.MID, MAJORS, "-1099.99").level);
        assertEquals(Level.STOP, of(Strategy.MID, MAJORS, "-1100").level);
        assertEquals(Level.HALF, of(Strategy.SHORT, WIDE, "-1000").level);
        assertEquals(Level.STOP, of(Strategy.SHORT, WIDE, "-2000").level);
        assertEquals(Level.HALF, of(Strategy.LONG_TERM, WIDE, "-1700").level);
        assertEquals(Level.STOP, of(Strategy.LONG_TERM, WIDE, "-3300").level);
        // 先賺再虧到剛好 13%：高點不是整數，仍然要算到
        assertEquals(Level.HALF, of(Strategy.MID, WIDE, "3333.33", "-1300").level);
        // 兩筆連乘到剛好 22%：0.8 × 0.975
        assertEquals(Level.STOP, of(Strategy.MID, WIDE, "-2000", "-250").level);
    }

    @Test
    public void lossStreakBoundaries() {
        assertEquals(Level.NORMAL, of(Strategy.MID, WIDE, repeat(19, "-1")).level);
        assertEquals(Level.STOP, of(Strategy.MID, WIDE, repeat(20, "-1")).level);
        assertEquals(Level.NORMAL, of(Strategy.MID, MAJORS, repeat(11, "-1")).level);
        assertEquals(Level.STOP, of(Strategy.MID, MAJORS, repeat(12, "-1")).level);
        assertEquals(Level.NORMAL, of(Strategy.SHORT, MAJORS, repeat(13, "-1")).level);
        assertEquals(Level.STOP, of(Strategy.SHORT, MAJORS, repeat(14, "-1")).level);
        assertEquals(Level.NORMAL, of(Strategy.LONG_TERM, MAJORS, repeat(60, "-1")).level);
    }

    @Test
    public void strictDependsOnWatchlistAndRiskAndIsReported() {
        assertTrue(of(Strategy.MID, MAJORS).strict);
        assertTrue(!of(Strategy.MID, WIDE).strict);
        assertTrue(!of(Strategy.SHORT, MAJORS).strict);
        assertTrue(!new Stats(Strategy.MID, List.of(), List.of(), MAJORS, 0.006).strict);
        assertTrue(new Stats(Strategy.MID, List.of(), List.of(), List.of("BTCUSDT"), 0.004).strict);
    }

    @Test
    public void curveCompoundsReturnsOnEquityAtEntry() {
        Stats s = of(Strategy.MID, WIDE, "1000", "-500", "-1000", "2000");
        // 1.1 → 1.045 → 0.9405 → 1.1286
        assertEquals(1 - 0.95 * 0.9, s.maxDrawdown, 1e-12);
        assertEquals(0, s.drawdown, 0);
        assertEquals(2, s.maxLossStreak);
        assertEquals(0, s.lossStreak);
        assertEquals(0.5, s.winRate, 0);
        assertEquals(0, s.pnl.compareTo(d("1500")));
        // 每筆預計虧 1000
        assertEquals(1.5, s.totalR, 1e-12);
        assertEquals(0.375, s.averageR, 1e-12);
        // 同樣賠 1000，進場時總資金不同，回撤就不同
        assertEquals(0.5, new Stats(Strategy.MID, List.of(closed(Strategy.MID, 1, "-1000", "2000")), List.of(), WIDE,
                0.005).drawdown, 1e-12);
        assertEquals(1, of(Strategy.MID, WIDE, "-25000", "-25000").drawdown, 0);
    }

    @Test
    public void breakevenNeitherExtendsNorResetsTheStreak() {
        Stats s = of(Strategy.MID, WIDE, repeat(19, "-1", "0"));
        assertEquals(19, s.lossStreak);
        assertEquals(1, s.breakevens);
        assertEquals(0, s.wins);
        assertEquals(Level.NORMAL, s.level);
        assertEquals(Level.STOP, of(Strategy.MID, WIDE, repeat(19, "-1", "0", "-1")).level);
        assertEquals(1, of(Strategy.MID, WIDE, repeat(19, "-1", "1", "-1")).lossStreak);
    }

    /** 真的含成本的打平：進場 9987、出場 10013，價差剛好等於現貨成本。 */
    @Test
    public void breakevenIsAfterCost() {
        L l = new L();
        OpenRequest q = mid("SOLUSDT");
        q.entry = q.signalClose = d("9987");
        q.stop = d("9000");
        q.qty = q.computedQty = d("0.03");
        String id = l.ledger.open(q).id;
        Trade t = l.ledger.close(id, d("10013"), T0 + 1, Trade.ExitReason.MANUAL);
        assertEquals(0, t.pnl().signum());
        assertEquals(0, t.r(), 0);
        assertEquals(1, l.ledger.stats(Strategy.MID, WIDE, 0.005).breakevens);
    }

    @Test
    public void emptyStatsHaveNoFakeZeroes() {
        Stats s = of(Strategy.MID, WIDE);
        assertNull(s.winRate);
        assertNull(s.totalR);
        assertNull(s.averageR);
        assertEquals(Level.NORMAL, s.level);
        assertNull(new Stats(null, List.of(), List.of(), WIDE, 0.005).level);
    }

    @Test
    public void overallCombinesStrategiesAndLongTermHasNoR() {
        L l = new L();
        String a = l.ledger.open(mid("SOLUSDT")).id;
        String b = l.ledger.open(longTerm("ETHUSDT")).id;
        OpenRequest bad = shortBtc();
        bad.rewardRisk = 1.0;
        bad.signalClose = d("120");
        l.ledger.open(bad);
        l.ledger.close(a, d("90"), T0 + 1, Trade.ExitReason.STOP_HIT);
        l.ledger.close(b, d("120"), T0 + 2, Trade.ExitReason.REBALANCE);
        Stats all = l.ledger.stats(null, WIDE, 0.005);
        assertEquals(2, all.count);
        assertEquals(1, all.open);
        assertEquals(0.5, all.winRate, 0);
        assertEquals(l.ledger.trade(a).r(), all.averageR, 0);
        assertEquals(2, all.violations);
        assertEquals(1, all.violatedTrades);
        assertNull(all.level);
        assertNull(l.ledger.stats(Strategy.LONG_TERM, WIDE, 0.005).averageR);
        assertEquals(0, l.ledger.stats(Strategy.MID, WIDE, 0.005).violations);
    }

    // ── 停手與確認 ──

    private static String lose(L l, int n, String exit) {
        OpenRequest q = mid("SOLUSDT");
        q.openedAt = T0 + n * HOUR;
        String id = l.ledger.open(q).id;
        l.ledger.close(id, d(exit), T0 + n * HOUR + 1, Trade.ExitReason.MANUAL);
        return id;
    }

    @Test
    public void haltStaysUntilAcknowledgedAndResetIsRecorded() {
        L l = new L();
        for (int i = 0; i < 20; i++) lose(l, i, "99");
        rejects(Code.NOT_HALTED, () -> l.ledger.acknowledgeHalt(Strategy.SHORT, WIDE, 0.005));
        // 之後賺回來，連虧歸零了，仍然是停手
        lose(l, 20, "150");
        Stats s = l.ledger.stats(Strategy.MID, WIDE, 0.005);
        assertEquals(0, s.lossStreak);
        assertEquals(Level.STOP, s.level);
        assertEquals(T0 + 19 * HOUR + 1, (long) s.haltedAt);

        HaltReset r = l.ledger.acknowledgeHalt(Strategy.MID, WIDE, 0.005);
        assertEquals(l.clock.now, r.at);
        assertEquals(21, r.tradeIds.size());
        assertEquals(List.of(r), new Ledger(l.kv, l.clock).haltResets());
        s = l.ledger.stats(Strategy.MID, WIDE, 0.005);
        assertEquals(Level.NORMAL, s.level);
        assertNull(s.haltedAt);
        assertEquals(0, s.drawdown, 0);
        assertEquals(20, s.maxLossStreak);
        assertTrue(s.maxDrawdown > 0);
        assertEquals(21, s.count);
        rejects(Code.NOT_HALTED, () -> l.ledger.acknowledgeHalt(Strategy.MID, WIDE, 0.005));

        // 確認之後才補登的虧損，就算時間填在以前也要算
        lose(l, 5, "99");
        assertEquals(1, l.ledger.stats(Strategy.MID, WIDE, 0.005).lossStreak);
        for (int i = 30; i < 49; i++) lose(l, i, "99");
        assertEquals(Level.STOP, l.ledger.stats(Strategy.MID, WIDE, 0.005).level);
        assertEquals(20, l.ledger.acknowledgeHalt(Strategy.MID, WIDE, 0.005).tradeIds.size());
    }

    @Test
    public void halfLineIsNotAHaltAndCannotBeReset() {
        L l = new L();
        for (int i = 0; i < 12; i++) lose(l, i, "50");
        assertEquals(Level.STOP, l.ledger.stats(Strategy.MID, WIDE, 0.005).level);
        L m = new L();
        for (int i = 0; i < 6; i++) lose(m, i, "50");
        assertEquals(Level.HALF, m.ledger.stats(Strategy.MID, WIDE, 0.005).level);
        rejects(Code.NOT_HALTED, () -> m.ledger.acknowledgeHalt(Strategy.MID, WIDE, 0.005));
        // 創新高就回到正常
        lose(m, 9, "500");
        assertEquals(Level.NORMAL, m.ledger.stats(Strategy.MID, WIDE, 0.005).level);
    }
}
