package tw.tradegate.rules;

import static org.junit.Assert.*;

import java.util.List;

import org.junit.Test;

public class MidTermTest {
    @Test
    public void fewerThan200BarsIsInsufficient() {
        MidTerm.Reading r = MidTerm.read(T.daily(T.flatThen(198, 100, 150)));
        assertEquals(MidTerm.State.INSUFFICIENT_DATA, r.state);
        assertNull(r.direction());
        assertEquals(MidTerm.State.INSUFFICIENT_DATA, MidTerm.read(T.daily()).state);
    }

    @Test
    public void exactly200BarsIsEnough() {
        assertEquals(MidTerm.State.LONG, MidTerm.read(T.daily(T.flatThen(199, 100, 150))).state);
    }

    @Test
    public void longNeedsAboveSmaAndTwentyDayHighClose() {
        MidTerm.Reading r = MidTerm.read(T.daily(T.flatThen(220, 100, 110)));
        assertEquals(MidTerm.State.LONG, r.state);
        assertEquals(110, r.high20, 0);
        assertEquals(100, r.low20, 0);
        assertEquals(105, r.stop, 0);
        assertEquals(5.0 / 110, r.stopDist, 1e-12);
    }

    @Test
    public void shortIsTheMirror() {
        MidTerm.Reading r = MidTerm.read(T.daily(T.flatThen(220, 100, 90)));
        assertEquals(MidTerm.State.SHORT, r.state);
        assertEquals(95, r.stop, 0);
    }

    /** 等於均線：不在上也不在下，兩邊都沒有訊號。 */
    @Test
    public void closeEqualToSmaGivesNoSignal() {
        MidTerm.Reading r = MidTerm.read(T.daily(T.flatThen(220, 100)));
        assertEquals(r.close, r.sma200, 0);
        assertEquals(r.close, r.high20, 0);
        assertEquals(MidTerm.State.NO_SIGNAL, r.state);
        assertFalse(r.aboveSma());
        assertFalse(r.belowSma());
    }

    /** 等於 20 日最高收盤（平了前高，沒有超過）也算訊號：規則是 >=。 */
    @Test
    public void closeEqualToPriorHighCloseIsASignal() {
        MidTerm.Reading tie = MidTerm.read(T.daily(T.flatThen(220, 100, 110, 105, 110)));
        assertEquals(MidTerm.State.LONG, tie.state);
        MidTerm.Reading below = MidTerm.read(T.daily(T.flatThen(220, 100, 110, 105, 109.99)));
        assertEquals(MidTerm.State.NO_SIGNAL, below.state);
        MidTerm.Reading tieLow = MidTerm.read(T.daily(T.flatThen(220, 100, 90, 95, 90)));
        assertEquals(MidTerm.State.SHORT, tieLow.state);
    }

    /** 20 日視窗含當日、只有 20 根：第 21 根之前的高點不算。 */
    @Test
    public void windowIsExactlyTwentyBarsIncludingToday() {
        double[] c = T.flatThen(200, 100, 120);
        double[] tail = new double[20];
        java.util.Arrays.fill(tail, 0, 19, 110);
        tail[19] = 115;
        double[] all = new double[c.length + 20];
        System.arraycopy(c, 0, all, 0, c.length);
        System.arraycopy(tail, 0, all, c.length, 20);
        // 120 在 20 根之外；視窗內最高是今天的 115
        assertEquals(MidTerm.State.LONG, MidTerm.read(T.daily(all)).state);
        all[all.length - 1] = 110;
        all[all.length - 20] = 120;
        // 120 還在視窗內
        List<Bar> bars = T.daily(all);
        assertEquals(120, MidTerm.read(bars).high20, 0);
        assertEquals(MidTerm.State.NO_SIGNAL, MidTerm.read(bars).state);
    }

    /** 在均線下創 20 日新高不是做多訊號。 */
    @Test
    public void breakoutOnWrongSideOfSmaIsNoSignal() {
        double[] c = new double[230];
        java.util.Arrays.fill(c, 0, 200, 200);
        java.util.Arrays.fill(c, 200, 229, 100);
        c[229] = 105;
        MidTerm.Reading r = MidTerm.read(T.daily(c));
        assertTrue(r.belowSma());
        assertEquals(105, r.high20, 0);
        assertEquals(MidTerm.State.NO_SIGNAL, r.state);
    }

    @Test
    public void stopDistanceBoundaryAtHalfPercent() {
        // 199 根 99、最後 100：止損 99.5，d = 0.5% 整，可以開
        MidTerm.Reading at = MidTerm.read(T.daily(T.flatThen(199, 99, 100)));
        assertEquals(MidTerm.State.LONG, at.state);
        assertEquals(0.005, at.stopDist, 0);
        assertFalse(MidTerm.stopTooClose(at.stopDist));
        // 199 根 100、最後 101：d = 0.495%，不開
        MidTerm.Reading under = MidTerm.read(T.daily(T.flatThen(199, 100, 101)));
        assertEquals(MidTerm.State.LONG, under.state);
        assertTrue(under.stopDist < 0.005);
        assertTrue(MidTerm.stopTooClose(under.stopDist));
    }

    @Test
    public void stopOnlyMovesInFavour() {
        assertEquals(105, MidTerm.trailStop(Direction.LONG, 100, 105), 0);
        assertEquals(100, MidTerm.trailStop(Direction.LONG, 100, 95), 0);
        assertEquals(95, MidTerm.trailStop(Direction.SHORT, 100, 95), 0);
        assertEquals(100, MidTerm.trailStop(Direction.SHORT, 100, 105), 0);
    }

    /** 止損追過現價就掛不出去了，要直接出場。 */
    @Test
    public void stopBeyondPriceMeansExitNow() {
        assertTrue(MidTerm.stopAlreadyPassed(Direction.LONG, 105, 104));
        assertTrue(MidTerm.stopAlreadyPassed(Direction.LONG, 105, 105));
        assertFalse(MidTerm.stopAlreadyPassed(Direction.LONG, 105, 105.1));
        assertTrue(MidTerm.stopAlreadyPassed(Direction.SHORT, 95, 96));
        assertFalse(MidTerm.stopAlreadyPassed(Direction.SHORT, 95, 94));
    }
}
