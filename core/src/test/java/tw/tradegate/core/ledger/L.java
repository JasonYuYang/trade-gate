package tw.tradegate.core.ledger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

import tw.tradegate.core.Fakes;
import tw.tradegate.rules.Direction;
import tw.tradegate.rules.Gate;
import tw.tradegate.rules.Strategy;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/** 帳本測試共用的小工具。 */
final class L {
    static final long T0 = 1_800_000_000_000L, HOUR = 3_600_000L;
    static final List<String> MAJORS = List.of("BTCUSDT", "ETHUSDT"), WIDE = List.of("BTCUSDT", "ETHUSDT", "SOLUSDT");

    final Fakes.MemoryKv kv = new Fakes.MemoryKv();
    final Fakes.FakeClock clock = new Fakes.FakeClock();
    final Ledger ledger = new Ledger(kv, clock);

    L() {
        clock.now = T0 + 1000 * HOUR;
    }

    static BigDecimal d(String s) {
        return new BigDecimal(s);
    }

    /** 沒有任何違規的中期現貨做多：進場 100、止損 90、總資金 10,000、風險 0.5%。 */
    static OpenRequest mid(String symbol) {
        OpenRequest q = new OpenRequest();
        q.symbol = symbol;
        q.strategy = Strategy.MID;
        q.direction = Direction.LONG;
        q.entry = d("100");
        q.stop = d("90");
        q.qty = d("4.8");
        q.computedQty = d("4.8");
        q.openedAt = T0;
        q.equity = d("10000");
        q.risk = 0.005;
        q.rewardRisk = 3.0;
        q.signalClose = d("100");
        q.gate = Gate.Decision.OPEN;
        return q;
    }

    /** 短期做空 BTC 永續。 */
    static OpenRequest shortBtc() {
        OpenRequest q = mid("BTCUSDT");
        q.strategy = Strategy.SHORT;
        q.direction = Direction.SHORT;
        q.stop = d("110");
        return q;
    }

    static OpenRequest longTerm(String symbol) {
        OpenRequest q = new OpenRequest();
        q.symbol = symbol;
        q.strategy = Strategy.LONG_TERM;
        q.direction = Direction.LONG;
        q.entry = d("100");
        q.qty = d("10");
        q.openedAt = T0;
        q.equity = d("10000");
        return q;
    }

    static List<Violation.Kind> kinds(Trade t) {
        List<Violation.Kind> out = new ArrayList<>();
        for (Violation v : t.violations) out.add(v.kind);
        return out;
    }

    /** 直接造一筆已出場、賺賠剛好是 pnl 的單（成本率極小到可以抵銷），用來測回撤邊界。 */
    static Trade closed(Strategy s, int n, String pnl, String equity) {
        Trade.Fields f = new Trade.Fields();
        f.id = "t" + n;
        f.symbol = "BTCUSDT";
        f.strategy = s;
        f.market = tw.tradegate.rules.Market.SPOT;
        f.direction = Direction.LONG;
        f.entry = d("1000");
        f.equity = d(equity);
        f.openedAt = T0 + n * HOUR;
        f.costRate = BigDecimal.ZERO;
        f.risk = 0.005;
        f.rewardRisk = 3.0;
        if (s != Strategy.LONG_TERM) f.stops.add(new Trade.StopMove(d("900"), f.openedAt));
        f.qty = d("10");
        f.exit = d("1000").add(d(pnl).divide(d("10")));
        f.closedAt = f.openedAt + 1;
        f.exitReason = Trade.ExitReason.MANUAL;
        Trade t = new Trade(f);
        assertEquals(0, t.pnl().compareTo(d(pnl)));
        return t;
    }

    static void rejects(LedgerException.Code code, Runnable r) {
        try {
            r.run();
        } catch (LedgerException e) {
            assertEquals(code, e.code);
            return;
        }
        fail("expected " + code);
    }
}
