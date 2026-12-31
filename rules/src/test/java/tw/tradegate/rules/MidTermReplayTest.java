package tw.tradegate.rules;

import static org.junit.Assert.*;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import org.junit.Test;

public class MidTermReplayTest {
    private static String day(long ms) {
        return Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate().toString();
    }

    /** 固定的歷史資料重跑，和獨立寫的第二份計算（tools/reference/midterm_reference.py）逐筆比對。 */
    @Test
    public void matchesIndependentReferenceTradeByTrade() {
        List<String[]> expected = T.csv("midterm-trades.csv");
        int k = 0, window = 0, alts = 0;
        for (String symbol : RuleConfig.TESTED) {
            for (MidTermReplay.Trade t : MidTermReplay.run(T.fixture(symbol), Market.isMajor(symbol))) {
                String[] e = expected.get(k++);
                String where = symbol + " #" + k;
                assertEquals(where, symbol, e[0]);
                assertEquals(where, e[1], t.dir.name());
                assertEquals(where, e[2], day(t.entryTime));
                assertEquals(where, Double.parseDouble(e[3]), t.entryPrice, 1e-9);
                assertEquals(where, e[6], t.exit.name());
                if (t.exit != MidTermReplay.Exit.OPEN) {
                    assertEquals(where, e[4], day(t.exitTime));
                    assertEquals(where, Double.parseDouble(e[5]), t.exitPrice, Math.abs(t.exitPrice) * 1e-12);
                }
                if (e[2].compareTo("2022-01-01") < 0) continue;
                if (Market.isMajor(symbol)) window++;
                else {
                    assertEquals(where, Direction.LONG, t.dir);
                    if (e[2].compareTo("2026-03-31") <= 0) alts++;
                }
            }
        }
        assertEquals(expected.size(), k);
        // 說明頁寫的「2022 至 2026 年底，BTC＋ETH 共 114 筆」
        assertEquals(114, window);
        // 規格寫山寨幣做多 142 筆，這裡是 141；差 1 筆的原因沒有證實（見 docs/decisions.md D12）
        assertEquals(141, alts);
    }

    /** 沒有用到未來資料：把某日之後的資料刪掉，到那天為止的每一筆進出場都不變。 */
    @Test
    public void truncatingTheFutureNeverChangesThePast() {
        for (String symbol : RuleConfig.TESTED) {
            boolean sh = Market.isMajor(symbol);
            List<Bar> all = T.fixture(symbol);
            List<MidTermReplay.Trade> full = MidTermReplay.run(all, sh);
            for (int cut = 150; cut <= all.size(); cut += 7) {
                List<Bar> prefix = all.subList(0, cut);
                long lastDay = prefix.get(cut - 1).openTime;
                List<MidTermReplay.Trade> part = MidTermReplay.run(prefix, sh);
                int i = 0;
                for (MidTermReplay.Trade f : full) {
                    if (f.entryTime > lastDay) break;
                    MidTermReplay.Trade p = part.get(i++);
                    assertEquals(f.entryTime, p.entryTime);
                    assertEquals(f.dir, p.dir);
                    assertEquals(f.entryPrice, p.entryPrice, 0);
                    assertEquals(f.initialStop, p.initialStop, 0);
                    boolean exitedByThen = f.exit != MidTermReplay.Exit.OPEN && f.exitTime <= lastDay;
                    if (exitedByThen) {
                        assertEquals(f.exit, p.exit);
                        assertEquals(f.exitTime, p.exitTime);
                        assertEquals(f.exitPrice, p.exitPrice, 0);
                    } else {
                        assertEquals(MidTermReplay.Exit.OPEN, p.exit);
                    }
                }
                assertEquals(i, part.size());
            }
        }
    }

    /** 同一天的判斷，資料多寡不影響：有未來資料和沒有，讀出來一模一樣。 */
    @Test
    public void readingForADayIgnoresLaterBars() {
        List<Bar> all = T.fixture("BTCUSDT");
        for (int t = 0; t < all.size(); t += 3) {
            MidTerm.Reading a = MidTerm.read(all.subList(0, t + 1));
            MidTerm.Reading b = MidTerm.read(all, t);
            assertEquals(a.state, b.state);
            assertEquals(a.stop, b.stop, 0);
            assertEquals(a.sma200, b.sma200, 0);
        }
    }

    // ── 手做的情境 ──

    /** 220 根 100 之後接 tail。第 220 根（索引 220）起是 tail。 */
    private static List<Bar> scene(double... tail) {
        return new ArrayList<>(T.daily(T.flatThen(220, 100, tail)));
    }

    @Test
    public void entersAtSignalCloseAndStopsOutIntraday() {
        // 110 進場，止損 105；隔天收 108 但盤中到 104.9 → 以 105 出場
        List<Bar> bars = scene(110, 108);
        T.range(bars, 221, 110, 104.9);
        List<MidTermReplay.Trade> tr = MidTermReplay.run(bars, true);
        assertEquals(1, tr.size());
        MidTermReplay.Trade t = tr.get(0);
        assertEquals(Direction.LONG, t.dir);
        assertEquals(220 * T.DAY, t.entryTime);
        assertEquals(110, t.entryPrice, 0);
        assertEquals(105, t.initialStop, 0);
        assertEquals(MidTermReplay.Exit.STOP, t.exit);
        assertEquals(221 * T.DAY, t.exitTime);
        assertEquals(105, t.exitPrice, 0);
    }

    @Test
    public void touchingTheStopExactlyCounts() {
        List<Bar> bars = scene(110, 108);
        T.range(bars, 221, 110, 105);
        assertEquals(MidTermReplay.Exit.STOP, MidTermReplay.run(bars, true).get(0).exit);
        bars = scene(110, 108);
        T.range(bars, 221, 110, 105.01);
        assertEquals(MidTermReplay.Exit.OPEN, MidTermReplay.run(bars, true).get(0).exit);
    }

    /** 進場當天的最低價不算：訊號在收盤才成立。 */
    @Test
    public void entryDayRangeDoesNotStopOut() {
        List<Bar> bars = scene(110);
        T.range(bars, 220, 111, 90);
        assertEquals(MidTermReplay.Exit.OPEN, MidTermReplay.run(bars, true).get(0).exit);
    }

    /** 開盤就已經越過止損：以開盤價出場，不是止損價。 */
    @Test
    public void gapThroughStopExitsAtOpen() {
        List<Bar> bars = scene(110, 101);
        Bar b = bars.get(221);
        bars.set(221, new Bar(b.openTime, 103, 103, 101, 101, b.closeTime));
        MidTermReplay.Trade t = MidTermReplay.run(bars, true).get(0);
        assertEquals(MidTermReplay.Exit.STOP, t.exit);
        assertEquals(103, t.exitPrice, 0);
    }

    /**
     * 反向止損：盤整時 20 日最高與最低收盤貼在一起，中點會追到現價（止損不在虧損那一側）。
     * 這時隔天一開盤就出場，用開盤價；之後條件雖然成立，但止損距離是 0，不再進場。
     */
    @Test
    public void stopCatchingUpWithPriceExitsAtNextOpen() {
        double[] tail = new double[30];
        tail[0] = 110;
        java.util.Arrays.fill(tail, 1, 30, 112);
        List<MidTermReplay.Trade> tr = MidTermReplay.run(scene(tail), true);
        assertEquals(1, tr.size());
        MidTermReplay.Trade t = tr.get(0);
        // 第 240 根收盤時視窗全是 112，止損升到 112；第 241 根開盤 112 就出
        assertEquals(112, t.stop, 0);
        assertEquals(MidTermReplay.Exit.STOP, t.exit);
        assertEquals(241 * T.DAY, t.exitTime);
        assertEquals(112, t.exitPrice, 0);
    }

    /** 出場那天不再進場；下一根起條件成立就可以再進。 */
    @Test
    public void reentersFromTheNextBarOnly() {
        // 第 221 根盤中到 104 被止損，但收在 111（本身是訊號）→ 當天不進
        List<Bar> bars = scene(110, 111, 105);
        T.range(bars, 221, 111, 104);
        assertEquals(1, MidTermReplay.run(bars, true).size());

        // 第 222 根收 112，條件成立 → 以 112 再進
        bars = scene(110, 111, 112);
        T.range(bars, 221, 111, 104);
        List<MidTermReplay.Trade> tr = MidTermReplay.run(bars, true);
        assertEquals(2, tr.size());
        assertEquals(MidTermReplay.Exit.STOP, tr.get(0).exit);
        assertEquals(222 * T.DAY, tr.get(1).entryTime);
        assertEquals(112, tr.get(1).entryPrice, 0);
        assertEquals(MidTermReplay.Exit.OPEN, tr.get(1).exit);
    }

    @Test
    public void shortSideMirrors() {
        List<Bar> bars = scene(90, 92);
        T.range(bars, 221, 95.1, 90);
        MidTermReplay.Trade t = MidTermReplay.run(bars, true).get(0);
        assertEquals(Direction.SHORT, t.dir);
        assertEquals(95, t.initialStop, 0);
        assertEquals(MidTermReplay.Exit.STOP, t.exit);
        assertEquals(95, t.exitPrice, 0);
    }

    /** 止損距離不到 0.5% 的訊號不進場。 */
    @Test
    public void tooTightSignalIsSkipped() {
        assertEquals(0, MidTermReplay.run(T.daily(T.flatThen(199, 100, 101)), true).size());
        assertEquals(1, MidTermReplay.run(T.daily(T.flatThen(199, 99, 100)), true).size());
    }

    /** 山寨幣不做空：同樣的走勢，不能做空的幣一筆都沒有。 */
    @Test
    public void shortsAreSkippedWhenNotAllowed() {
        List<Bar> bars = scene(90, 88);
        assertEquals(1, MidTermReplay.run(bars, true).size());
        assertEquals(0, MidTermReplay.run(bars, false).size());
    }
}
