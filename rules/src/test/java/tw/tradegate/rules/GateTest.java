package tw.tradegate.rules;

import static org.junit.Assert.*;

import java.util.List;

import org.junit.Test;

public class GateTest {
    /** 什麼條件都沒中的一筆。 */
    private static Gate.Input clean(Strategy s, Direction d) {
        Gate.Input in = new Gate.Input();
        in.strategy = s;
        in.direction = d;
        in.stopDist = 0.05;
        in.vol30 = 0.50;
        in.funding7d = 0.00005;
        in.eventWithin24h = false;
        return in;
    }

    @Test
    public void nothingHitMeansOpen() {
        for (Strategy s : new Strategy[] {Strategy.MID, Strategy.SHORT}) {
            for (Direction d : Direction.values()) {
                Gate.Result r = Gate.decide(clean(s, d));
                assertEquals(Gate.Decision.OPEN, r.decision);
                assertTrue(r.halvings.isEmpty() && r.blocks.isEmpty() && r.unknowns.isEmpty());
            }
        }
    }

    @Test
    public void volatilityAbove72PercentHalves() {
        Gate.Input in = clean(Strategy.MID, Direction.LONG);
        in.vol30 = 0.72; // 等於門檻：不算
        assertEquals(Gate.Decision.OPEN, Gate.decide(in).decision);
        in.vol30 = 0.7201;
        assertEquals(List.of(Gate.Reason.HIGH_VOL), Gate.decide(in).halvings);
        assertEquals(Gate.Decision.HALF, Gate.decide(in).decision);
        in.strategy = Strategy.SHORT;
        assertEquals(Gate.Decision.HALF, Gate.decide(in).decision);
    }

    @Test
    public void wideStopHalvesMidOnly() {
        Gate.Input in = clean(Strategy.MID, Direction.SHORT);
        in.stopDist = 0.10; // 等於門檻：不算
        assertEquals(Gate.Decision.OPEN, Gate.decide(in).decision);
        in.stopDist = 0.1001;
        assertEquals(List.of(Gate.Reason.WIDE_STOP), Gate.decide(in).halvings);
        in.strategy = Strategy.SHORT;
        assertEquals(Gate.Decision.OPEN, Gate.decide(in).decision);
    }

    @Test
    public void fundingThresholdsForLongs() {
        Gate.Input mid = clean(Strategy.MID, Direction.LONG);
        mid.funding7d = 0.000299;
        assertEquals(Gate.Decision.OPEN, Gate.decide(mid).decision);
        mid.funding7d = 0.0003; // 等於門檻：算（規則是 ≥）
        assertEquals(List.of(Gate.Reason.FUNDING_HIGH), Gate.decide(mid).halvings);

        Gate.Input sh = clean(Strategy.SHORT, Direction.LONG);
        sh.funding7d = 0.000099;
        assertEquals(Gate.Decision.OPEN, Gate.decide(sh).decision);
        sh.funding7d = 0.0001;
        assertEquals(Gate.Decision.HALF, Gate.decide(sh).decision);
    }

    /** 資金費率高只影響做多。 */
    @Test
    public void highFundingDoesNotHalveShorts() {
        Gate.Input in = clean(Strategy.MID, Direction.SHORT);
        in.funding7d = 0.001;
        assertEquals(Gate.Decision.OPEN, Gate.decide(in).decision);
        in.strategy = Strategy.SHORT;
        assertEquals(Gate.Decision.OPEN, Gate.decide(in).decision);
    }

    @Test
    public void negativeFundingBlocksShortTermShortsOnly() {
        Gate.Input in = clean(Strategy.SHORT, Direction.SHORT);
        in.funding7d = 0.0; // 等於 0：可以
        assertEquals(Gate.Decision.OPEN, Gate.decide(in).decision);
        in.funding7d = -0.000001;
        Gate.Result r = Gate.decide(in);
        assertEquals(Gate.Decision.NO_OPEN, r.decision);
        assertEquals(List.of(Gate.Reason.FUNDING_NEGATIVE_NO_SHORT), r.blocks);
        in.strategy = Strategy.MID;
        assertEquals(Gate.Decision.OPEN, Gate.decide(in).decision);
    }

    @Test
    public void eventAndDrawdownHalve() {
        Gate.Input in = clean(Strategy.SHORT, Direction.LONG);
        in.eventWithin24h = true;
        assertEquals(List.of(Gate.Reason.EVENT_SOON), Gate.decide(in).halvings);
        in = clean(Strategy.MID, Direction.SHORT);
        in.drawdown = DrawdownLines.Level.HALF;
        assertEquals(List.of(Gate.Reason.DRAWDOWN_HALF), Gate.decide(in).halvings);
        assertEquals(Gate.Decision.HALF, Gate.decide(in).decision);
    }

    /** 中一項＝減半開；中兩項以上＝不開。 */
    @Test
    public void twoHalvingConditionsMeanNoOpen() {
        Gate.Input in = clean(Strategy.MID, Direction.LONG);
        in.vol30 = 0.80;
        assertEquals(Gate.Decision.HALF, Gate.decide(in).decision);
        in.eventWithin24h = true;
        Gate.Result r = Gate.decide(in);
        assertEquals(Gate.Decision.NO_OPEN, r.decision);
        assertEquals(List.of(Gate.Reason.HIGH_VOL, Gate.Reason.EVENT_SOON), r.halvings);
        in.stopDist = 0.12;
        in.funding7d = 0.0005;
        in.drawdown = DrawdownLines.Level.HALF;
        r = Gate.decide(in);
        assertEquals(5, r.halvings.size());
        assertEquals(Gate.Decision.NO_OPEN, r.decision);
    }

    @Test
    public void stopTooCloseOrStopLineBlocks() {
        Gate.Input in = clean(Strategy.MID, Direction.LONG);
        in.stopDist = 0.005;
        assertEquals(Gate.Decision.OPEN, Gate.decide(in).decision);
        in.stopDist = 0.00499;
        assertEquals(List.of(Gate.Reason.STOP_TOO_CLOSE), Gate.decide(in).blocks);

        in = clean(Strategy.SHORT, Direction.LONG);
        in.stopDist = 0.01;
        assertEquals(Gate.Decision.OPEN, Gate.decide(in).decision);
        in.stopDist = 0.00999;
        assertEquals(Gate.Decision.NO_OPEN, Gate.decide(in).decision);

        in = clean(Strategy.MID, Direction.LONG);
        in.drawdown = DrawdownLines.Level.STOP;
        assertEquals(List.of(Gate.Reason.STOP_LINE), Gate.decide(in).blocks);
        assertEquals(Gate.Decision.NO_OPEN, Gate.decide(in).decision);
    }

    /** 資金費率缺漏：不當成 0。用得到它的情況一律「無法判斷」。 */
    @Test
    public void missingFundingIsUnknownNotZero() {
        Gate.Input in = clean(Strategy.MID, Direction.LONG);
        in.funding7d = null;
        Gate.Result r = Gate.decide(in);
        assertEquals(Gate.Decision.UNKNOWN, r.decision);
        assertEquals(List.of(Gate.Reason.FUNDING_MISSING), r.unknowns);

        in = clean(Strategy.SHORT, Direction.SHORT);
        in.funding7d = null;
        assertEquals(Gate.Decision.UNKNOWN, Gate.decide(in).decision);
        in = clean(Strategy.SHORT, Direction.LONG);
        in.funding7d = null;
        assertEquals(Gate.Decision.UNKNOWN, Gate.decide(in).decision);
    }

    /** 中期做空用不到資金費率，缺了也能判斷。 */
    @Test
    public void midTermShortDoesNotNeedFunding() {
        Gate.Input in = clean(Strategy.MID, Direction.SHORT);
        in.funding7d = null;
        Gate.Result r = Gate.decide(in);
        assertEquals(Gate.Decision.OPEN, r.decision);
        assertTrue(r.unknowns.isEmpty());
    }

    /** 缺的資料只可能讓結果更嚴：一項減半＋一項未知，不能說「減半開」。 */
    @Test
    public void oneHalvingPlusUnknownIsUnknown() {
        Gate.Input in = clean(Strategy.MID, Direction.LONG);
        in.vol30 = 0.80;
        in.eventWithin24h = null;
        Gate.Result r = Gate.decide(in);
        assertEquals(Gate.Decision.UNKNOWN, r.decision);
        assertEquals(List.of(Gate.Reason.EVENT_UNKNOWN), r.unknowns);
    }

    /** 已知的條件已經足夠不開時，缺資料也還是不開。 */
    @Test
    public void knownNoOpenWinsOverUnknown() {
        Gate.Input in = clean(Strategy.MID, Direction.LONG);
        in.vol30 = 0.80;
        in.stopDist = 0.12;
        in.funding7d = null;
        assertEquals(Gate.Decision.NO_OPEN, Gate.decide(in).decision);

        in = clean(Strategy.MID, Direction.LONG);
        in.stopDist = 0.001;
        in.vol30 = null;
        Gate.Result r = Gate.decide(in);
        assertEquals(Gate.Decision.NO_OPEN, r.decision);
        assertEquals(List.of(Gate.Reason.VOL_MISSING), r.unknowns);
    }

    @Test
    public void longTermHasNoGate() {
        assertThrows(IllegalArgumentException.class, () -> Gate.decide(clean(Strategy.LONG_TERM, Direction.LONG)));
    }
}
