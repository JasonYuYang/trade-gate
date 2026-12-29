package tw.tradegate.rules;

import static org.junit.Assert.*;

import java.math.BigDecimal;

import org.junit.Test;

public class SizingTest {
    private static Sizing.Input btc() {
        Sizing.Input in = new Sizing.Input();
        in.equity = 10_000;
        in.risk = 0.01;
        in.direction = Direction.LONG;
        in.entry = 50_000;
        in.stop = 47_000;
        in.stepSize = new BigDecimal("0.001");
        in.minQty = new BigDecimal("0.001");
        in.minNotional = new BigDecimal("100");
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
        in.stepSize = new BigDecimal("0.01");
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
        in.notionalLeft = 700;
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
        in.notionalLeft = 100; // 0.002 BTC = 100，剛好等於最小名目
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
}
