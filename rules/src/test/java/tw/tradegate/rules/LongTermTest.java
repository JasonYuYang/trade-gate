package tw.tradegate.rules;

import static org.junit.Assert.*;

import java.util.List;

import org.junit.Test;

public class LongTermTest {
    @Test
    public void turnsOnOnlyAboveThePriorNDayHighClose() {
        // 前 20 日最高收盤 100（不含當日）
        List<Bar> eq = T.daily(T.flatThen(20, 100, 100));
        assertFalse(LongTerm.step(false, eq, 20, 20));
        List<Bar> up = T.daily(T.flatThen(20, 100, 100.01));
        assertTrue(LongTerm.step(false, up, 20, 20));
    }

    @Test
    public void turnsOffOnlyBelowThePriorHalfNDayLowClose() {
        // N=20 → 看前 10 日最低收盤
        List<Bar> eq = T.daily(T.flatThen(10, 100, 100));
        assertTrue(LongTerm.step(true, eq, 10, 20));
        List<Bar> down = T.daily(T.flatThen(10, 100, 99.99));
        assertFalse(LongTerm.step(true, down, 10, 20));
    }

    /** 「不含當日」：今天自己創的高不會擋自己；視窗只有 N 根。 */
    @Test
    public void windowExcludesTodayAndOlderBars() {
        double[] c = T.flatThen(21, 100, 105);
        c[0] = 500; // 第 0 根在前 20 日之外（當日是第 21 根）
        assertTrue(LongTerm.step(false, T.daily(c), 21, 20));
        c[1] = 500; // 第 1 根在前 20 日之內
        assertFalse(LongTerm.step(false, T.daily(c), 21, 20));
    }

    @Test
    public void notEnoughHistoryKeepsTheLineAsItIs() {
        List<Bar> few = T.daily(T.flatThen(19, 100, 200));
        assertFalse(LongTerm.step(false, few, 19, 20));
        assertTrue(LongTerm.step(true, T.daily(100, 1), 1, 20));
    }

    @Test
    public void linesKeepTheirOwnState() {
        // 100 根平盤後創新高：四條線全開
        double[] c = T.flatThen(100, 100, 110);
        LongTerm.Reading r = LongTerm.read(T.daily(c));
        assertEquals(4, r.onCount);

        // 再平 12 天後跌到 105：低於前 10 日（N=20 的一半）最低收盤 110 → 只有 20 線關（40 線看前 20 日，裡面還有 100）
        double[] d = new double[c.length + 13];
        System.arraycopy(c, 0, d, 0, c.length);
        java.util.Arrays.fill(d, c.length, d.length - 1, 110);
        d[d.length - 1] = 105;
        r = LongTerm.read(T.daily(d));
        assertArrayEquals(new boolean[] {false, true, true, true}, new boolean[] {r.on[0], r.on[1], r.on[2], r.on[3]});
    }

    private static LongTerm.Reading then(double[] c, double next) {
        double[] d = java.util.Arrays.copyOf(c, c.length + 1);
        d[c.length] = next;
        return LongTerm.read(T.daily(d));
    }

    /** 畫面說「低於 X 就賣光」：下一根剛好等於 X 不變，低一點點就真的全關。用真的規則往下走一天來對。 */
    @Test
    public void sellAndReducePricesAreExactlyWhereTheRuleFlips() {
        java.util.Random random = new java.util.Random(7);
        int one = 0, many = 0;
        for (int round = 0; round < 300; round++) {
            double[] c = new double[160];
            c[0] = 100;
            for (int i = 1; i < c.length; i++) c[i] = c[i - 1] * (1 + random.nextGaussian() * 0.03);
            LongTerm.Reading r = LongTerm.read(T.daily(c));
            if (r.onCount == 0) {
                assertNull(r.sellBelow);
                assertNull(r.reduceBelow);
                continue;
            }
            assertTrue(r.reduceBelow >= r.sellBelow);
            assertTrue(then(c, r.reduceBelow).onCount >= r.onCount);
            assertTrue(then(c, r.reduceBelow - 1e-9).onCount < r.onCount);
            assertTrue(then(c, r.sellBelow).onCount > 0);
            assertEquals(0, then(c, r.sellBelow - 1e-9).onCount);
            if (r.reduceBelow > r.sellBelow) many++;
            else one++;
        }
        assertTrue(one + " " + many, one > 10 && many > 10);
    }

    @Test
    public void targetShareFormula() {
        // 50% × 開啟數 ÷ 4 × min(1, 25% ÷ 波動)
        assertEquals(0.5, LongTerm.targetShare(4, 0.20), 1e-12);
        assertEquals(0.5, LongTerm.targetShare(4, 0.25), 1e-12);
        assertEquals(0.25, LongTerm.targetShare(4, 0.50), 1e-12);
        assertEquals(0.125, LongTerm.targetShare(2, 0.50), 1e-12);
        assertEquals(0.0, LongTerm.targetShare(0, 0.50), 0);
    }

    @Test
    public void volNeeds91Bars() {
        assertNull(LongTerm.read(T.daily(T.flatThen(90, 100))).vol90);
        assertNull(LongTerm.read(T.daily(T.flatThen(90, 100))).target);
        assertNotNull(LongTerm.read(T.daily(T.flatThen(91, 100))).vol90);
    }

    @Test
    public void rebalanceOnlyBeyondTwentyPercentRelative() {
        assertEquals(LongTerm.Advice.HOLD, LongTerm.advise(0.25, 0.25));
        assertEquals(LongTerm.Advice.HOLD, LongTerm.advise(0.30, 0.25));    // 剛好 +20%
        assertEquals(LongTerm.Advice.HOLD, LongTerm.advise(0.20, 0.25));    // 剛好 −20%
        assertEquals(LongTerm.Advice.ADJUST, LongTerm.advise(0.301, 0.25));
        assertEquals(LongTerm.Advice.ADJUST, LongTerm.advise(0.199, 0.25));
        assertEquals(LongTerm.Advice.ADJUST, LongTerm.advise(0.0, 0.25));
    }

    @Test
    public void zeroTargetWithHoldingsMeansSell() {
        assertEquals(LongTerm.Advice.SELL_ALL, LongTerm.advise(0.01, 0));
        assertEquals(LongTerm.Advice.HOLD, LongTerm.advise(0, 0));
    }

    /** 沒有用到未來資料：刪掉某日之後的資料，那天的開關不變。 */
    @Test
    public void stateOnADayIgnoresLaterBars() {
        List<Bar> all = T.fixture("ETHUSDT");
        int[] lines = RuleConfig.LONG_LINES;
        boolean[] on = new boolean[lines.length];
        for (int t = 0; t < all.size(); t++) {
            for (int k = 0; k < lines.length; k++) on[k] = LongTerm.step(on[k], all, t, lines[k]);
            if (t % 97 == 0) {
                LongTerm.Reading r = LongTerm.read(all.subList(0, t + 1));
                for (int k = 0; k < lines.length; k++) assertEquals(on[k], r.on[k]);
            }
        }
    }
}
