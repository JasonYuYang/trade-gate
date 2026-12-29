package tw.tradegate.rules;

import static org.junit.Assert.*;

import java.util.ArrayList;
import java.util.List;

import org.junit.Test;

public class ShortTermTest {
    private static final List<Bar> UP = T.daily(T.flatThen(220, 100, 110));     // 日線在均線上
    private static final List<Bar> DOWN = T.daily(T.flatThen(220, 100, 90));    // 日線在均線下
    private static final List<Bar> FLAT = T.daily(T.flatThen(220, 100));        // 等於均線

    /** 60 根 4 小時棒，最高 101、最低 99、收 100；再接 tail（最高最低就是開收的範圍）。 */
    private static List<Bar> h4(double... tail) {
        List<Bar> out = new ArrayList<>(T.series(T.H4, T.flatThen(60, 100, tail)));
        for (int i = 0; i < 60; i++) T.range(out, i, 101, 99);
        return out;
    }

    @Test
    public void longBreakoutAboveDailySma() {
        ShortTerm.Reading r = ShortTerm.read(UP, h4(102));
        assertEquals(ShortTerm.State.LONG, r.state);
        assertEquals(101, r.high55, 0);
        assertEquals(99, r.low55, 0);
        // 最近 20 根：最高 102（訊號棒）、最低 99
        assertEquals(100.5, r.stop, 0);
        assertEquals(1.5 / 102, r.stopDist, 1e-12);
    }

    /** 收盤等於前 55 根最高價不算突破：規則是 >。 */
    @Test
    public void closeEqualToPriorHighIsNotABreakout() {
        assertEquals(ShortTerm.State.NO_SIGNAL, ShortTerm.read(UP, h4(101)).state);
        assertEquals(ShortTerm.State.LONG, ShortTerm.read(UP, h4(101.01)).state);
        assertEquals(ShortTerm.State.NO_SIGNAL, ShortTerm.read(DOWN, h4(99)).state);
        assertEquals(ShortTerm.State.SHORT, ShortTerm.read(DOWN, h4(98.99)).state);
    }

    /** 前 55 根不含訊號棒：訊號棒自己的最高價不擋自己。只看 55 根，更早的高點不算。 */
    @Test
    public void windowExcludesSignalBarAndOlderBars() {
        List<Bar> bars = h4(102);
        T.range(bars, 60, 150, 100);
        assertEquals(ShortTerm.State.LONG, ShortTerm.read(UP, bars).state);

        T.range(bars, 4, 200, 99);   // 訊號棒往前第 56 根：在視窗外
        assertEquals(ShortTerm.State.LONG, ShortTerm.read(UP, bars).state);
        T.range(bars, 5, 200, 99);   // 往前第 55 根：在視窗內
        assertEquals(ShortTerm.State.NO_SIGNAL, ShortTerm.read(UP, bars).state);
    }

    @Test
    public void directionFollowsDailySma() {
        assertEquals(ShortTerm.State.NO_SIGNAL, ShortTerm.read(DOWN, h4(102)).state);
        assertEquals(ShortTerm.State.NO_SIGNAL, ShortTerm.read(UP, h4(98)).state);
        assertEquals(ShortTerm.State.NO_SIGNAL, ShortTerm.read(FLAT, h4(102)).state);
        assertEquals(ShortTerm.State.NO_SIGNAL, ShortTerm.read(FLAT, h4(98)).state);
    }

    /** 訊號後已過 1 根：不追。再過一根就只是沒有訊號。 */
    @Test
    public void signalExpiresAfterOneBar() {
        assertEquals(ShortTerm.State.MISSED_LONG, ShortTerm.read(UP, h4(102, 101.5)).state);
        assertNull(ShortTerm.read(UP, h4(102, 101.5)).direction());
        assertEquals(ShortTerm.State.NO_SIGNAL, ShortTerm.read(UP, h4(102, 101.5, 101.5)).state);
        assertEquals(ShortTerm.State.MISSED_SHORT, ShortTerm.read(DOWN, h4(98, 98.5)).state);
        // 連續兩根都突破：最新那根本身就是訊號
        assertEquals(ShortTerm.State.LONG, ShortTerm.read(UP, h4(102, 103)).state);
    }

    @Test
    public void needs56FourHourBarsAnd200DailyBars() {
        List<Bar> few = new ArrayList<>(T.series(T.H4, T.flatThen(54, 100, 200)));
        assertEquals(ShortTerm.State.INSUFFICIENT_DATA, ShortTerm.read(UP, few).state);
        List<Bar> enough = new ArrayList<>(T.series(T.H4, T.flatThen(55, 100, 200)));
        assertEquals(ShortTerm.State.LONG, ShortTerm.read(UP, enough).state);
        assertEquals(ShortTerm.State.INSUFFICIENT_DATA,
                ShortTerm.read(T.daily(T.flatThen(198, 100, 110)), h4(102)).state);
    }

    @Test
    public void stopDistanceBoundaryAtOnePercent() {
        assertFalse(ShortTerm.stopTooClose(0.01));
        assertTrue(ShortTerm.stopTooClose(0.0099999));
    }

    @Test
    public void stopOnlyMovesInFavour() {
        assertEquals(100, ShortTerm.trailStop(Direction.LONG, 100, 99), 0);
        assertEquals(101, ShortTerm.trailStop(Direction.LONG, 100, 101), 0);
        assertEquals(100, ShortTerm.trailStop(Direction.SHORT, 100, 101), 0);
    }
}
