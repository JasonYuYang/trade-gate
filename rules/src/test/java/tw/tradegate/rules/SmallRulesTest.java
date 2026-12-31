package tw.tradegate.rules;

import static org.junit.Assert.*;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.junit.Test;

/** 指標、資金費率平均、回撤線。 */
public class SmallRulesTest {
    @Test
    public void smaAndChannels() {
        List<Bar> b = T.daily(1, 2, 3, 4, 5);
        assertEquals(4.0, Indicators.sma(b, 4, 3), 0);
        assertEquals(5.0, Indicators.highestClose(b, 4, 3), 0);
        assertEquals(3.0, Indicators.lowestClose(b, 4, 3), 0);
        assertEquals(3.0, Indicators.highestClose(b, 2, 3), 0);
        assertThrows(IllegalArgumentException.class, () -> Indicators.sma(b, 1, 3));
    }

    /** 年化波動＝日報酬樣本標準差 × √365。報酬 +10%、−10%、+10%：樣本標準差 0.11547。 */
    @Test
    public void annualVolIsSampleStdTimesSqrt365() {
        List<Bar> b = T.daily(100, 110, 99, 108.9);
        double sd = Math.sqrt((2 * Math.pow(0.1 - 1.0 / 30, 2) + Math.pow(-0.1 - 1.0 / 30, 2)) / 2);
        assertEquals(sd * Math.sqrt(365), Indicators.annualVol(b, 3, 3), 1e-12);
        assertEquals(0.11547 * Math.sqrt(365), Indicators.annualVol(b, 3, 3), 1e-4);
        assertThrows(IllegalArgumentException.class, () -> Indicators.annualVol(b, 3, 4));
    }

    @Test
    public void fundingAverageUsesLatest21() {
        List<Double> r = new ArrayList<>(Collections.nCopies(21, 0.0001));
        assertEquals(0.0001, Funding.average7d(r), 1e-15);
        r.add(0, 0.5); // 更舊的第 22 筆不算
        assertEquals(0.0001, Funding.average7d(r), 1e-15);
        r.set(21, 0.0022); // 最新一筆
        assertEquals(0.0002, Funding.average7d(r), 1e-15);
    }

    /** 缺漏就是未取得（null），不是 0。 */
    @Test
    public void fundingMissingIsNull() {
        assertNull(Funding.average7d(null));
        assertNull(Funding.average7d(new ArrayList<>()));
        assertNull(Funding.average7d(Collections.nCopies(20, 0.0001)));
        List<Double> hole = new ArrayList<>(Collections.nCopies(21, 0.0001));
        hole.set(7, null);
        assertNull(Funding.average7d(hole));
        hole.set(7, Double.NaN);
        assertNull(Funding.average7d(hole));
        // 全部是 0 是「取得了，而且是 0」
        assertEquals(Double.valueOf(0.0), Funding.average7d(Collections.nCopies(21, 0.0)));
    }

    private static DrawdownLines.Level mid(double dd, int streak, boolean strict) {
        return DrawdownLines.level(Strategy.MID, dd, streak, strict);
    }

    @Test
    public void drawdownLines() {
        DrawdownLines.Level ok = DrawdownLines.Level.NORMAL, half = DrawdownLines.Level.HALF, stop = DrawdownLines.Level.STOP;
        assertEquals(ok, mid(0.1299, 0, false));
        assertEquals(half, mid(0.13, 0, false));
        assertEquals(half, mid(0.2199, 0, false));
        assertEquals(stop, mid(0.22, 0, false));
        assertEquals(ok, mid(0, 19, false)); // 「超過」19 筆才停手
        assertEquals(stop, mid(0, 20, false));

        assertEquals(ok, mid(0.0649, 0, true));
        assertEquals(half, mid(0.065, 0, true));
        assertEquals(stop, mid(0.11, 0, true));
        assertEquals(ok, mid(0, 11, true));
        assertEquals(stop, mid(0, 12, true));

        assertEquals(ok, DrawdownLines.level(Strategy.SHORT, 0.0999, 13, false));
        assertEquals(half, DrawdownLines.level(Strategy.SHORT, 0.10, 13, false));
        assertEquals(stop, DrawdownLines.level(Strategy.SHORT, 0.20, 0, false));
        assertEquals(stop, DrawdownLines.level(Strategy.SHORT, 0, 14, false));

        assertEquals(ok, DrawdownLines.level(Strategy.LONG_TERM, 0.1699, 99, false));
        assertEquals(half, DrawdownLines.level(Strategy.LONG_TERM, 0.17, 99, false));
        assertEquals(stop, DrawdownLines.level(Strategy.LONG_TERM, 0.33, 0, false));
    }

    /** 只有 BTC、ETH 而且每筆不超過 0.5% 才用較嚴的門檻；調低風險不會讓門檻變鬆。 */
    @Test
    public void strictMidThresholdSelection() {
        assertTrue(DrawdownLines.strictMid(List.of("BTCUSDT", "ETHUSDT"), 0.005));
        assertTrue(DrawdownLines.strictMid(List.of("ETHUSDT"), 0.0025));
        assertFalse(DrawdownLines.strictMid(List.of("BTCUSDT", "ETHUSDT"), 0.0051));
        assertFalse(DrawdownLines.strictMid(List.of("BTCUSDT", "ETHUSDT", "SOLUSDT"), 0.005));
        assertFalse(DrawdownLines.strictMid(List.of(), 0.005));
    }

    @Test
    public void configHasAVersion() {
        assertTrue(RuleConfig.VERSION.matches("\\d+\\.\\d+\\.\\d+"));
    }
}
