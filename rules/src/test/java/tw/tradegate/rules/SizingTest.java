package tw.tradegate.rules;

import static org.junit.Assert.*;

import java.math.BigDecimal;

import org.junit.Test;

public class SizingTest {
    static Filters f(String step, String minQty, String minNotional) {
        return new Filters(new BigDecimal(step), new BigDecimal(minQty), new BigDecimal(minNotional));
    }

    /** 核對例：BTC 永續。 */
    private static Sizing.Input btc() {
        Sizing.Input in = new Sizing.Input();
        in.equity = 10_000;
        in.risk = 0.01;
        in.direction = Direction.LONG;
        in.entry = 50_000;
        in.stop = 47_000;
        in.filters = f("0.001", "0.001", "100");
        in.maintMargin = 0.005;
        return in;
    }

    /** 必過的核對例：每個數字各一個斷言。 */
    @Test
    public void workedExample() {
        Sizing.Result r = Sizing.size(btc());
        assertEquals(0.06, r.stopDist, 1e-12);
        assertEquals(new BigDecimal("0.032"), r.qty);
        assertEquals(1600.0, r.notional, 1e-9);
        assertEquals(3, r.leverage);
        assertEquals(533.33, r.margin, 0.01);
        assertEquals(98.56, r.lossAtStop, 1e-9);
        assertEquals(33_501, r.liquidation, 1.0);
        assertFalse(r.tooSmall);
    }

    @Test
    public void halvingHalvesRiskFirst() {
        Sizing.Input in = btc();
        in.risk = Limits.effectiveRisk(0.01, true);
        Sizing.Result r = Sizing.size(in);
        // 10000 × 0.5% ÷ 6.16% = 811.69 → 0.016 BTC
        assertEquals(new BigDecimal("0.016"), r.qty);
        assertEquals(800.0, r.notional, 1e-9);
    }

    @Test
    public void quantityRoundsDownNeverUp() {
        Sizing.Input in = btc();
        in.filters = f("0.01", "0.01", "100");
        // 0.03246… → 0.03，不會進位成 0.04
        assertEquals(new BigDecimal("0.03"), Sizing.size(in).qty);
    }

    @Test
    public void exactMultipleOfStepIsKept() {
        Sizing.Input in = btc();
        in.risk = 0.5; // 被單筆 0.5 倍上限卡住：5000 ÷ 50000 = 0.1
        Sizing.Result r = Sizing.size(in);
        assertEquals(0, new BigDecimal("0.1").compareTo(r.qty));
        assertEquals(5000.0, r.notional, 1e-9);
    }

    @Test
    public void cappedByRemainingNotional() {
        Sizing.Input in = btc();
        in.futuresNotionalUsed = 9300;
        Sizing.Result r = Sizing.size(in);
        assertEquals(new BigDecimal("0.014"), r.qty);
        assertEquals(700.0, r.notional, 1e-9);
    }

    @Test
    public void tooSmallIsReportedNotBumpedUp() {
        Sizing.Input in = btc();
        in.equity = 100; // 想要的名目 16.2 → 0.000 BTC
        Sizing.Result r = Sizing.size(in);
        assertTrue(r.tooSmall);
        assertEquals(0, BigDecimal.ZERO.compareTo(r.qty));

        in.equity = 500; // 81.2 → 0.001 BTC = 50，低於最小名目 100
        r = Sizing.size(in);
        assertEquals(new BigDecimal("0.001"), r.qty);
        assertTrue(r.tooSmall);
    }

    @Test
    public void exactlyMinimumIsAllowed() {
        Sizing.Input in = btc();
        in.futuresNotionalUsed = 9900; // 0.002 BTC = 100，剛好等於最小名目
        Sizing.Result r = Sizing.size(in);
        assertEquals(new BigDecimal("0.002"), r.qty);
        assertFalse(r.tooSmall);
    }

    @Test
    public void leverageSteps() {
        assertEquals(3, Sizing.leverage(0.06));
        // 1 ÷ (2d + 1%) = 3 → d = 16.166…%；再寬一點就掉到 2
        assertEquals(3, Sizing.leverage(0.1616));
        assertEquals(2, Sizing.leverage(0.1617));
        // 1 ÷ (2d + 1%) = 2 → d = 24.5%
        assertEquals(2, Sizing.leverage(0.2449));
        assertEquals(1, Sizing.leverage(0.2451));
        assertEquals(1, Sizing.leverage(0.9));
        assertEquals(3, Sizing.leverage(0.005));
    }

    @Test
    public void shortLiquidationIsAboveEntry() {
        Sizing.Input in = btc();
        in.direction = Direction.SHORT;
        in.stop = 53_000;
        Sizing.Result r = Sizing.size(in);
        assertEquals(new BigDecimal("0.032"), r.qty);
        // (1600 + 533.33) ÷ (0.032 × 1.005)
        assertEquals(66_335, r.liquidation, 1.0);
        assertTrue(r.liquidation > in.stop);
    }

    @Test
    public void oneTimesLongHasNoLiquidationPrice() {
        Sizing.Input in = btc();
        in.stop = 35_000; // d = 30% → 1 倍
        Sizing.Result r = Sizing.size(in);
        assertEquals(1, r.leverage);
        assertTrue(Double.isNaN(r.liquidation));
    }

    /** 反向止損：做多的止損在進場價上方（或做空在下方）不能算。 */
    @Test
    public void stopOnWrongSideIsRejected() {
        Sizing.Input in = btc();
        in.stop = 51_000;
        assertThrows(IllegalArgumentException.class, () -> Sizing.size(in));
        in.stop = 50_000;
        assertThrows(IllegalArgumentException.class, () -> Sizing.size(in));
        in.direction = Direction.SHORT;
        in.stop = 49_000;
        assertThrows(IllegalArgumentException.class, () -> Sizing.size(in));
    }

    // ── 現貨 ──

    private static Sizing.Input sol(double equity) {
        Sizing.Input in = new Sizing.Input();
        in.market = Market.SPOT;
        in.direction = Direction.LONG;
        in.equity = equity;
        in.risk = 0.005;
        in.entry = 100;
        in.stop = 95;
        in.filters = f("0.001", "0.001", "5");
        return in;
    }

    /** 現貨：1 倍、沒有保證金和強平價，成本用現貨的 0.26%。 */
    @Test
    public void spotLongHasNoLeverageMarginOrLiquidation() {
        Sizing.Result r = Sizing.size(sol(1000));
        // 1000 × 0.5% ÷ (5% + 0.26%) = 95.057 → 0.950 SOL
        assertEquals(new BigDecimal("0.950"), r.qty);
        assertEquals(95.0, r.notional, 1e-9);
        assertEquals(1, r.leverage);
        assertTrue(Double.isNaN(r.margin));
        assertTrue(Double.isNaN(r.liquidation));
        assertEquals(95.0 * 0.0526, r.lossAtStop, 1e-9);
        assertFalse(r.tooSmall);
        assertEquals(0, r.requiredCapital, 0);
    }

    @Test
    public void spotCannotShort() {
        Sizing.Input in = sol(1000);
        in.direction = Direction.SHORT;
        in.stop = 105;
        assertThrows(IllegalArgumentException.class, () -> Sizing.size(in));
    }

    /** 現金不足就縮小數量，而且留得下進場手續費與滑價。 */
    @Test
    public void spotShrinksToAvailableCash() {
        Sizing.Input in = sol(1000);
        in.cashUsed = 950;
        Sizing.Result r = Sizing.size(in);
        assertEquals(new BigDecimal("0.499"), r.qty); // 50 ÷ 1.0013 = 49.93
        assertTrue(r.notional * (1 + RuleConfig.SPOT_COST / 2) <= 50);
    }

    /** 合約的保證金也要付得起。 */
    @Test
    public void futuresMarginMustFitInCash() {
        Sizing.Input in = btc();
        in.cashUsed = 9900; // 只剩 100
        Sizing.Result r = Sizing.size(in);
        assertTrue(r.margin + r.notional * RuleConfig.FUTURES_COST / 2 <= 100);
        assertEquals(new BigDecimal("0.005"), r.qty);
    }

    /** 本金 300：BTC 合約低於最小名目，要跳過並說出所需本金。 */
    @Test
    public void capital300CannotShortBtc() {
        Sizing.Input in = btc();
        in.equity = 300;
        in.risk = 0.005;
        in.direction = Direction.SHORT;
        in.stop = 53_000;
        Sizing.Result r = Sizing.size(in);
        assertTrue(r.tooSmall);
        // 100 × (6% + 0.16%) ÷ 0.5% = 1232
        assertEquals(1232, r.requiredCapital, 0);
        in.equity = 1232;
        assertFalse(Sizing.size(in).tooSmall);
        in.equity = 1231;
        assertTrue(Sizing.size(in).tooSmall);
    }

    /** 止損單也要達到最小金額：買得進但賣不掉的部位不能開。 */
    @Test
    public void spotStopOrderMustAlsoMeetTheMinimum() {
        Sizing.Input in = sol(55);
        in.stop = 90;
        in.risk = 0.01;
        // 想要 55 × 1% ÷ 10.26% = 5.36 → 0.053 SOL：買 5.3 可以，止損賣出只有 0.052 × 90 = 4.68
        Sizing.Result r = Sizing.size(in);
        assertEquals(new BigDecimal("0.053"), r.qty);
        assertTrue(r.tooSmall);
        assertTrue(r.requiredCapital > 55);
    }

    /** 已占用的現金要算進所需本金，不能說出比現有還少的數字。 */
    @Test
    public void requiredCapitalCountsWhatIsAlreadyUsed() {
        Sizing.Input in = sol(300);
        in.cashUsed = 298;
        Sizing.Result r = Sizing.size(in);
        assertTrue(r.tooSmall);
        assertTrue(r.requiredCapital > 303);
        Sizing.Input fut = btc();
        fut.futuresNotionalUsed = 9990;
        assertTrue(Sizing.size(fut).tooSmall);
        assertEquals(10_090, Sizing.size(fut).requiredCapital, 0);
    }

    /** 照顯示的所需本金一定下得了；少 1 塊就不行（往上取整最多多 1 塊，邊界再加 1）。 */
    @Test
    public void requiredCapitalIsExactForRandomInputs() {
        java.util.Random rnd = new java.util.Random(7);
        double[] price = {50_000, 2_000, 100, 500, 1.2, 0.8, 0.1, 15};
        String[] spotStep = {"0.00001", "0.0001", "0.001", "0.001", "0.1", "0.1", "1", "0.01"};
        int seen = 0;
        for (int i = 0; i < 60_000; i++) {
            Sizing.Input in = new Sizing.Input();
            int c = rnd.nextInt(8);
            boolean fut = c < 2 && rnd.nextBoolean();
            in.market = fut ? Market.FUTURES : Market.SPOT;
            in.direction = fut && rnd.nextBoolean() ? Direction.SHORT : Direction.LONG;
            in.entry = price[c] * (0.5 + rnd.nextDouble());
            double d = 0.005 + rnd.nextDouble() * 0.25;
            in.stop = in.direction == Direction.LONG ? in.entry * (1 - d) : in.entry * (1 + d);
            in.risk = rnd.nextBoolean() ? 0.005 : 0.0025;
            in.equity = 20 + rnd.nextDouble() * 3000;
            in.cashUsed = rnd.nextInt(3) == 0 ? in.equity * rnd.nextDouble() : 0;
            in.futuresNotionalUsed = fut && rnd.nextInt(3) == 0 ? in.equity * rnd.nextDouble() : 0;
            in.filters = fut ? f("0.001", "0.001", c == 0 ? "100" : "20")
                    : f(spotStep[c], spotStep[c], c == 6 ? "1" : "5");
            Sizing.Result r = Sizing.size(in);
            if (!r.tooSmall) continue;
            seen++;
            assertTrue(r.requiredCapital > in.equity);
            Sizing.Input at = in.copy();
            at.equity = r.requiredCapital;
            assertFalse(Sizing.size(at).tooSmall);
            at.equity = r.requiredCapital - 2;
            if (at.equity > 0) assertTrue(Sizing.size(at).tooSmall);
        }
        assertTrue(seen > 5_000);
    }

    /** 單價低、數量級距很細，或風險% 小到不合理時，也要很快算完。 */
    @Test(timeout = 5000)
    public void requiredCapitalIsFoundQuickly() {
        Sizing.Input fine = btc();
        fine.market = Market.SPOT;
        fine.equity = 5;
        fine.entry = 0.0000114;
        fine.stop = 0.0000084;
        fine.filters = f("0.000001", "0.000001", "10");
        assertTrue(Sizing.size(fine).requiredCapital > 10);
        for (double risk = 1e-6; risk > 1e-30; risk /= 3) {
            Sizing.Input in = btc();
            in.risk = risk;
            assertTrue(Sizing.size(in).requiredCapital > in.equity);
        }
    }
}
