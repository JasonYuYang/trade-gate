package tw.tradegate.rules;

import static org.junit.Assert.*;

import java.util.ArrayList;
import java.util.List;

import org.junit.Test;

public class CoinCheckTest {
    /** 日線收在最後一根剛收盤的時刻。 */
    private static CoinCheck.Input in(String symbol, double... closes) {
        CoinCheck.Input in = new CoinCheck.Input();
        in.symbol = symbol;
        in.daily = T.daily(closes);
        in.now = closes.length * T.DAY + 60_000;
        in.funding7d = 0.00005;
        in.eventWithin24h = false;
        // 對齊同一個時刻的 4 小時線：沒有訊號
        List<Bar> h4 = new ArrayList<>();
        long first = closes.length * T.DAY - 60 * T.H4;
        for (int i = 0; i < 60; i++) {
            long o = first + i * T.H4;
            h4.add(new Bar(o, 100, 200, 50, 100, o + T.H4 - 1));
        }
        in.h4 = h4;
        return in;
    }

    @Test
    public void marketChoice() {
        assertEquals(Market.SPOT, Market.of(Strategy.MID, "SOLUSDT", Direction.LONG));
        assertEquals(Market.SPOT, Market.of(Strategy.MID, "BTCUSDT", Direction.LONG));
        assertEquals(Market.FUTURES, Market.of(Strategy.MID, "ETHUSDT", Direction.SHORT));
        assertNull(Market.of(Strategy.MID, "SOLUSDT", Direction.SHORT));
        assertNull(Market.of(Strategy.SHORT, "SOLUSDT", Direction.LONG));
        assertEquals(Market.FUTURES, Market.of(Strategy.SHORT, "BTCUSDT", Direction.LONG));
        assertNull(Market.of(Strategy.LONG_TERM, "SOLUSDT", Direction.LONG));
        assertEquals(Market.SPOT, Market.of(Strategy.LONG_TERM, "BTCUSDT", Direction.LONG));
    }

    @Test
    public void altLongIsASpotSignal() {
        CoinCheck.Result r = CoinCheck.evaluate(in("SOLUSDT", T.flatThen(220, 100, 101.2)));
        assertEquals(CoinCheck.Kind.SIGNAL, r.mid.kind);
        assertEquals(Market.SPOT, r.mid.market);
        assertEquals(Gate.Decision.OPEN, r.mid.gate.decision);
        assertEquals(CoinCheck.Kind.NOT_APPLICABLE, r.shortTerm.kind);
        assertNull(r.longTerm);
        assertTrue(r.tested);
    }

    /** 山寨幣做空被擋；BTC 同樣走勢可以。 */
    @Test
    public void altShortIsBlocked() {
        double[] c = T.flatThen(220, 100, 98.8);
        assertEquals(CoinCheck.Kind.ALT_NO_SHORT, CoinCheck.evaluate(in("SOLUSDT", c)).mid.kind);
        CoinCheck.Result btc = CoinCheck.evaluate(in("BTCUSDT", c));
        assertEquals(CoinCheck.Kind.SIGNAL, btc.mid.kind);
        assertEquals(Market.FUTURES, btc.mid.market);
        assertEquals(CoinCheck.Kind.NO_SIGNAL, btc.shortTerm.kind);
        assertNotNull(btc.longTerm);
    }

    @Test
    public void untestedCoinIsMarked() {
        assertFalse(CoinCheck.evaluate(in("PEPEUSDT", T.flatThen(220, 100, 101.2))).tested);
    }

    @Test
    public void shortHistorySaysHowManyDaysAreMissing() {
        CoinCheck.Result r = CoinCheck.evaluate(in("NEWUSDT", T.flatThen(149, 100, 120)));
        assertEquals(CoinCheck.Kind.NO_DATA, r.mid.kind);
        assertEquals(50, r.mid.barsMissing);
        assertEquals(Bars.Problem.OK, r.mid.problem);
    }

    /** 還沒收盤的最後一根不影響判斷。 */
    @Test
    public void openBarIsIgnored() {
        CoinCheck.Input a = in("SOLUSDT", T.flatThen(220, 100, 101.2));
        CoinCheck.Input b = in("SOLUSDT", T.flatThen(220, 100, 101.2, 500));
        b.now = a.now;
        b.h4 = a.h4;
        CoinCheck.Result ra = CoinCheck.evaluate(a), rb = CoinCheck.evaluate(b);
        assertEquals(ra.mid.kind, rb.mid.kind);
        assertEquals(ra.mid.stop, rb.mid.stop, 0);
        assertEquals(ra.dailyCloseAt, rb.dailyCloseAt);
        assertEquals(221 * T.DAY, ra.dailyCloseAt);
    }

    @Test
    public void gapStaleOrMissingDataGivesNoSignal() {
        CoinCheck.Input gap = in("BTCUSDT", T.flatThen(220, 100, 101.2));
        gap.daily = new ArrayList<>(gap.daily);
        gap.daily.remove(100);
        CoinCheck.Result r = CoinCheck.evaluate(gap);
        assertEquals(CoinCheck.Kind.NO_DATA, r.mid.kind);
        assertEquals(Bars.Problem.GAP, r.mid.problem);
        assertEquals(CoinCheck.Kind.NO_DATA, r.shortTerm.kind);

        CoinCheck.Input old = in("BTCUSDT", T.flatThen(220, 100, 101.2));
        old.now += T.DAY;
        assertEquals(Bars.Problem.STALE, CoinCheck.evaluate(old).mid.problem);

        CoinCheck.Input none = in("BTCUSDT", T.flatThen(220, 100, 101.2));
        none.daily = null;
        assertEquals(Bars.Problem.EMPTY, CoinCheck.evaluate(none).mid.problem);
    }

    /** 4 小時線壞掉只影響短期。 */
    @Test
    public void brokenFourHourDataOnlyAffectsShortTerm() {
        CoinCheck.Input x = in("BTCUSDT", T.flatThen(220, 100, 101.2));
        x.h4 = null;
        CoinCheck.Result r = CoinCheck.evaluate(x);
        assertEquals(CoinCheck.Kind.SIGNAL, r.mid.kind);
        assertEquals(CoinCheck.Kind.NO_DATA, r.shortTerm.kind);
    }

    /** 台北 07:59 還是昨天的判斷，08:00 之後沒有新日線就是過期，不能沿用。 */
    @Test
    public void yesterdaysSignalIsNotTodays() {
        CoinCheck.Input x = in("SOLUSDT", T.flatThen(220, 100, 101.2));
        x.now = 222 * T.DAY - 60_000;
        assertEquals(CoinCheck.Kind.SIGNAL, CoinCheck.evaluate(x).mid.kind);
        x.now = 222 * T.DAY;
        assertEquals(CoinCheck.Kind.NO_DATA, CoinCheck.evaluate(x).mid.kind);
    }
}
