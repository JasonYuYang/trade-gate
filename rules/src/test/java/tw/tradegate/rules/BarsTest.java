package tw.tradegate.rules;

import static org.junit.Assert.*;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import org.junit.Test;

public class BarsTest {
    private static long taipei(int y, int mo, int d, int h, int mi) {
        return LocalDateTime.of(y, mo, d, h, mi).atZone(ZoneId.of("Asia/Taipei")).toInstant().toEpochMilli();
    }

    private static long utc(int y, int mo, int d, int h, int mi) {
        return LocalDateTime.of(y, mo, d, h, mi).toInstant(ZoneOffset.UTC).toEpochMilli();
    }

    private static Bar day(int y, int mo, int d) {
        long open = utc(y, mo, d, 0, 0);
        return new Bar(open, 100, 101, 99, 100, open + T.DAY - 1);
    }

    @Test
    public void barIsClosedOnlyAfterItsLastMillisecond() {
        Bar b = day(2026, 12, 28);
        assertFalse(Bars.closed(b, b.closeTime - 1));
        assertFalse(Bars.closed(b, b.closeTime));
        assertTrue(Bars.closed(b, b.closeTime + 1));
    }

    /** 日線在 UTC 00:00 切分，也就是台北 08:00。 */
    @Test
    public void dailyBarClosesAtEightInTaipei() {
        Bar b = day(2026, 12, 28);
        assertEquals(utc(2026, 12, 29, 0, 0), taipei(2026, 12, 29, 8, 0));
        assertFalse(Bars.closed(b, taipei(2026, 12, 29, 7, 59)));
        assertTrue(Bars.closed(b, taipei(2026, 12, 29, 8, 0)));
    }

    /** 最後一根不能直接當成已收盤：台北 08:00 前，29 日那根還沒收。 */
    @Test
    public void lastBarIsDroppedWhileStillOpen() {
        List<Bar> raw = List.of(day(2026, 12, 27), day(2026, 12, 28), day(2026, 12, 29));
        List<Bar> at = Bars.closedOnly(raw, taipei(2026, 12, 30, 7, 59));
        assertEquals(2, at.size());
        assertEquals(utc(2026, 12, 28, 0, 0), at.get(1).openTime);
        assertEquals(3, Bars.closedOnly(raw, taipei(2026, 12, 30, 8, 0)).size());
        assertEquals(0, Bars.closedOnly(raw, utc(2026, 12, 27, 12, 0)).size());
    }

    /** 跨日與跨年：台北 1/1 早上 07:59 還是用 12/30 那根，08:00 才換成 12/31。 */
    @Test
    public void crossesYearBoundaryInTaipeiTime() {
        List<Bar> raw = List.of(day(2026, 12, 30), day(2026, 12, 31), day(2027, 1, 1));
        List<Bar> before = Bars.closedOnly(raw, taipei(2027, 1, 1, 7, 59));
        assertEquals(utc(2026, 12, 30, 0, 0), before.get(before.size() - 1).openTime);
        List<Bar> after = Bars.closedOnly(raw, taipei(2027, 1, 1, 8, 0));
        assertEquals(utc(2026, 12, 31, 0, 0), after.get(after.size() - 1).openTime);
    }

    @Test
    public void fourHourBarsCloseOnUtcGrid() {
        long open = utc(2026, 12, 29, 0, 0);
        Bar b = new Bar(open, 1, 1, 1, 1, open + T.H4 - 1);
        assertFalse(Bars.closed(b, taipei(2026, 12, 29, 11, 59)));
        assertTrue(Bars.closed(b, taipei(2026, 12, 29, 12, 0)));
    }

    @Test
    public void continuousSeriesIsOk() {
        assertEquals(Bars.Problem.OK, Bars.check(T.daily(1, 2, 3), T.DAY));
        assertEquals(Bars.Problem.EMPTY, Bars.check(new ArrayList<>(), T.DAY));
    }

    @Test
    public void gapDuplicateAndDisorderAreProblems() {
        List<Bar> gap = new ArrayList<>(T.daily(1, 2, 3, 4));
        gap.remove(2);
        assertEquals(Bars.Problem.GAP, Bars.check(gap, T.DAY));

        List<Bar> dup = new ArrayList<>(T.daily(1, 2, 3));
        dup.add(1, dup.get(1));
        assertEquals(Bars.Problem.DUPLICATE, Bars.check(dup, T.DAY));

        List<Bar> rev = new ArrayList<>(T.daily(1, 2, 3));
        rev.add(rev.remove(0));
        assertEquals(Bars.Problem.OUT_OF_ORDER, Bars.check(rev, T.DAY));
    }

    @Test
    public void misalignedOrBrokenPricesAreProblems() {
        List<Bar> off = new ArrayList<>();
        off.add(new Bar(T.HOUR, 1, 1, 1, 1, T.HOUR + T.DAY - 1));
        assertEquals(Bars.Problem.MISALIGNED, Bars.check(off, T.DAY));

        for (double bad : new double[] {0, -1, Double.NaN}) {
            List<Bar> b = new ArrayList<>();
            b.add(new Bar(0, bad, bad, bad, bad, T.DAY - 1));
            assertEquals(Bars.Problem.BAD_PRICE, Bars.check(b, T.DAY));
        }
        List<Bar> b = new ArrayList<>();
        b.add(new Bar(0, 5, 4, 6, 5, T.DAY - 1));
        assertEquals(Bars.Problem.BAD_PRICE, Bars.check(b, T.DAY));
    }

    /** 舊資料不能當成今天的：最後一根必須是剛收盤的那一根。 */
    @Test
    public void staleSeriesIsNotFresh() {
        List<Bar> bars = T.daily(1, 2, 3); // 第 0、1、2 天
        assertEquals(Bars.Problem.OK, Bars.checkFresh(bars, T.DAY, 3 * T.DAY));
        assertEquals(Bars.Problem.OK, Bars.checkFresh(bars, T.DAY, 4 * T.DAY - 1));
        assertEquals(Bars.Problem.STALE, Bars.checkFresh(bars, T.DAY, 4 * T.DAY));
    }

    @Test
    public void realFixturesHaveNoGaps() {
        assertEquals(Bars.Problem.OK, Bars.check(T.fixture("BTCUSDT"), T.DAY));
        assertEquals(Bars.Problem.OK, Bars.check(T.fixture("ETHUSDT"), T.DAY));
    }
}
