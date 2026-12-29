package tw.tradegate.rules;

import static org.junit.Assert.*;

import java.util.List;

import org.junit.Test;

public class LimitsTest {
    private static Limits.Input ok(Strategy s) {
        Limits.Input in = new Limits.Input();
        in.strategy = s;
        in.risk = 0.005;
        in.rewardRisk = 3;
        in.signalClose = 100;
        in.stop = 90;
        in.price = 100;
        return in;
    }

    @Test
    public void defaultsPass() {
        assertEquals(0.005, new Limits.Input().risk, 0);
        assertTrue(Limits.check(ok(Strategy.MID)).isEmpty());
        assertTrue(Limits.check(ok(Strategy.SHORT)).isEmpty());
    }

    @Test
    public void perTradeRiskCaps() {
        Limits.Input in = ok(Strategy.MID);
        in.risk = 0.02;
        assertTrue(Limits.check(in).isEmpty());
        in.risk = 0.0201;
        assertTrue(Limits.check(in).contains(Limits.Block.RISK_ABOVE_CAP));
        in = ok(Strategy.SHORT);
        in.risk = 0.01;
        assertTrue(Limits.check(in).isEmpty());
        in.risk = 0.0101;
        assertEquals(List.of(Limits.Block.RISK_ABOVE_CAP), Limits.check(in));
    }

    @Test
    public void totalOpenRiskCapUsesHalvedRisk() {
        Limits.Input in = ok(Strategy.MID);
        in.openRisk = 0.015;
        in.risk = 0.005; // 合計剛好 2%
        assertTrue(Limits.check(in).isEmpty());
        in.risk = 0.01;  // 合計 2.5%
        assertEquals(List.of(Limits.Block.TOTAL_RISK), Limits.check(in));
        in.halved = true; // 減半後 0.5%，合計 2%
        assertTrue(Limits.check(in).isEmpty());
        assertEquals(0.005, Limits.effectiveRisk(0.01, true), 0);
        assertEquals(0.01, Limits.effectiveRisk(0.01, false), 0);
    }

    @Test
    public void notionalBudget() {
        assertEquals(1.0, Limits.notionalLeft(0), 0);
        assertEquals(0.25, Limits.notionalLeft(0.75), 1e-12);
        assertEquals(0, Limits.notionalLeft(1.2), 0);
        Limits.Input in = ok(Strategy.MID);
        in.openNotional = 1.0;
        assertEquals(List.of(Limits.Block.NO_NOTIONAL_LEFT), Limits.check(in));
    }

    @Test
    public void rewardRiskMustBeBetweenTwoAndFive() {
        Limits.Input in = ok(Strategy.MID);
        in.rewardRisk = 2;
        assertTrue(Limits.check(in).isEmpty());
        in.rewardRisk = 5;
        assertTrue(Limits.check(in).isEmpty());
        in.rewardRisk = 1.99;
        assertEquals(List.of(Limits.Block.REWARD_RISK_LOW), Limits.check(in));
        in.rewardRisk = 5.01;
        assertEquals(List.of(Limits.Block.REWARD_RISK_HIGH), Limits.check(in));
    }

    /** 訊號收盤 100、止損 90：離開超過 2.5 就不追。 */
    @Test
    public void chaseLimitIsAQuarterOfStopDistance() {
        assertFalse(Limits.chasing(100, 90, 102.5));
        assertTrue(Limits.chasing(100, 90, 102.51));
        assertFalse(Limits.chasing(100, 90, 97.5));
        assertTrue(Limits.chasing(100, 90, 97.49));
        // 做空：訊號收盤 100、止損 110
        assertFalse(Limits.chasing(100, 110, 97.5));
        assertTrue(Limits.chasing(100, 110, 97.4));
        Limits.Input in = ok(Strategy.MID);
        in.price = 103;
        assertEquals(List.of(Limits.Block.CHASE), Limits.check(in));
    }
}
