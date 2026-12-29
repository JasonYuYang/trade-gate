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

    @Test
    public void drawdownLines() {
        // 中期，每筆風險 1%
        assertEquals(DrawdownLines.Level.NORMAL, DrawdownLines.level(Strategy.MID, 0.1299, 0, 0.01));
        assertEquals(DrawdownLines.Level.HALF, DrawdownLines.level(Strategy.MID, 0.13, 0, 0.01));
        assertEquals(DrawdownLines.Level.HALF, DrawdownLines.level(Strategy.MID, 0.2199, 0, 0.01));
        assertEquals(DrawdownLines.Level.STOP, DrawdownLines.level(Strategy.MID, 0.22, 0, 0.01));
        // 連虧「超過」11 筆
        assertEquals(DrawdownLines.Level.NORMAL, DrawdownLines.level(Strategy.MID, 0, 11, 0.01));
        assertEquals(DrawdownLines.Level.STOP, DrawdownLines.level(Strategy.MID, 0, 12, 0.01));

        assertEquals(DrawdownLines.Level.HALF, DrawdownLines.level(Strategy.SHORT, 0.10, 13, 0.005));
        assertEquals(DrawdownLines.Level.STOP, DrawdownLines.level(Strategy.SHORT, 0.20, 0, 0.005));
        assertEquals(DrawdownLines.Level.STOP, DrawdownLines.level(Strategy.SHORT, 0, 14, 0.005));

        assertEquals(DrawdownLines.Level.NORMAL, DrawdownLines.level(Strategy.LONG_TERM, 0.1699, 99, 0));
        assertEquals(DrawdownLines.Level.HALF, DrawdownLines.level(Strategy.LONG_TERM, 0.17, 99, 0));
        assertEquals(DrawdownLines.Level.STOP, DrawdownLines.level(Strategy.LONG_TERM, 0.33, 0, 0));
    }

    /** 中期回撤線以 1% 為準，平均風險較低時按比例縮小，最低一半。 */
    @Test
    public void midLinesScaleWithAverageRisk() {
        assertEquals(1.0, DrawdownLines.midScale(0.01), 0);
        assertEquals(0.75, DrawdownLines.midScale(0.0075), 1e-12);
        assertEquals(0.5, DrawdownLines.midScale(0.005), 0);
        assertEquals(0.5, DrawdownLines.midScale(0.001), 0);
        assertEquals(1.0, DrawdownLines.midScale(0.02), 0);
        // 平均風險 0.5%：減半線 6.5%、停手線 11%
        assertEquals(DrawdownLines.Level.NORMAL, DrawdownLines.level(Strategy.MID, 0.0649, 0, 0.005));
        assertEquals(DrawdownLines.Level.HALF, DrawdownLines.level(Strategy.MID, 0.065, 0, 0.005));
        assertEquals(DrawdownLines.Level.STOP, DrawdownLines.level(Strategy.MID, 0.11, 0, 0.005));
    }

    @Test
    public void configHasAVersion() {
        assertTrue(RuleConfig.VERSION.matches("\\d+\\.\\d+\\.\\d+"));
    }
}
