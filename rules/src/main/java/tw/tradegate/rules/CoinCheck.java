package tw.tradegate.rules;

import java.util.List;

/**
 * 一個幣今天的完整判斷：把資料檢查、訊號、市場選擇和減半條件串起來。
 * 小工具和 App 都用這一份，兩邊才不會說出不同的話。風險額度和倉位在 Allocator。
 */
public final class CoinCheck {
    private CoinCheck() {}

    public enum Kind {
        /** 價格資料缺漏、重複、中斷、過期或根數不足：不產生訊號。 */
        NO_DATA,
        /** 這個幣不做這個策略（山寨幣的短期與長期）。 */
        NOT_APPLICABLE,
        NO_SIGNAL,
        /** 山寨幣出現做空訊號：不做。 */
        ALT_NO_SHORT,
        /** 短期訊號已經過了 1 根，不追。 */
        MISSED,
        /** 有訊號，看 gate 的結果。 */
        SIGNAL
    }

    public static final class Input {
        public String symbol;
        /** 幣安給的原始 K 棒（可以含還沒收盤的最後一根）。沒有就傳 null。 */
        public List<Bar> daily, h4;
        public long now;
        public Double funding7d;
        public Boolean eventWithin24h;
        public DrawdownLines.Level midDrawdown = DrawdownLines.Level.NORMAL;
        public DrawdownLines.Level shortDrawdown = DrawdownLines.Level.NORMAL;
    }

    /** 中期或短期的結果。 */
    public static final class Signal {
        public final Kind kind;
        /** NO_DATA 時的原因；OK 表示資料完整但根數不足。 */
        public final Bars.Problem problem;
        /** 根數不足時還差幾根，否則 0。 */
        public final int barsMissing;
        /** SIGNAL、ALT_NO_SHORT、MISSED 時的方向。 */
        public final Direction direction;
        public final Market market;
        /** 只有 SIGNAL 有。 */
        public final Gate.Result gate;
        public final double stop, stopDist;

        Signal(Kind kind, Bars.Problem problem, int barsMissing, Direction direction, Market market,
               Gate.Result gate, double stop, double stopDist) {
            this.kind = kind;
            this.problem = problem;
            this.barsMissing = barsMissing;
            this.direction = direction;
            this.market = market;
            this.gate = gate;
            this.stop = stop;
            this.stopDist = stopDist;
        }

        static Signal plain(Kind kind) {
            return new Signal(kind, Bars.Problem.OK, 0, null, null, null, Double.NaN, Double.NaN);
        }

        static Signal noData(Bars.Problem p, int missing) {
            return new Signal(Kind.NO_DATA, p, missing, null, null, null, Double.NaN, Double.NaN);
        }
    }

    public static final class Result {
        public final String symbol;
        public final boolean tested;
        public final Signal mid, shortTerm;
        /** 日線資料不能用時是 null。 */
        public final MidTerm.Reading midReading;
        public final ShortTerm.Reading shortReading;
        /** 只有 BTC、ETH 有；日線資料不能用時是 null。 */
        public final LongTerm.Reading longTerm;
        public final Double vol30;
        /** 訊號用的最後一根日線的收盤時間（下一根的開盤）；沒有可用資料是 0。 */
        public final long dailyCloseAt;

        Result(String symbol, Signal mid, Signal shortTerm, MidTerm.Reading midReading,
               ShortTerm.Reading shortReading, LongTerm.Reading longTerm, Double vol30, long dailyCloseAt) {
            this.symbol = symbol;
            this.tested = Market.isTested(symbol);
            this.mid = mid;
            this.shortTerm = shortTerm;
            this.midReading = midReading;
            this.shortReading = shortReading;
            this.longTerm = longTerm;
            this.vol30 = vol30;
            this.dailyCloseAt = dailyCloseAt;
        }
    }

    public static Result evaluate(Input in) {
        boolean major = Market.isMajor(in.symbol);
        Signal notApplicable = Signal.plain(Kind.NOT_APPLICABLE);
        List<Bar> daily = in.daily == null ? List.of() : Bars.closedOnly(in.daily, in.now);
        Bars.Problem p = Bars.checkFresh(daily, RuleConfig.DAY_MS, in.now);
        if (p != Bars.Problem.OK) {
            Signal bad = Signal.noData(p, 0);
            return new Result(in.symbol, bad, major ? bad : notApplicable, null, null, null, null, 0);
        }
        int end = daily.size() - 1;
        long closeAt = daily.get(end).closeTime + 1;
        MidTerm.Reading m = MidTerm.read(daily);
        Double vol30 = Indicators.has(end, RuleConfig.HALF_VOL_DAYS + 1)
                ? Indicators.annualVol(daily, end, RuleConfig.HALF_VOL_DAYS) : null;
        LongTerm.Reading lt = major ? LongTerm.read(daily) : null;
        if (m.state == MidTerm.State.INSUFFICIENT_DATA) {
            Signal few = Signal.noData(Bars.Problem.OK, RuleConfig.SMA_DAYS - daily.size());
            return new Result(in.symbol, few, major ? few : notApplicable, m, null, lt, vol30, closeAt);
        }

        Signal mid;
        if (m.direction() == null) mid = Signal.plain(Kind.NO_SIGNAL);
        else mid = signal(in, Strategy.MID, m.direction(), m.stop, m.stopDist, vol30, in.midDrawdown);

        if (!major) return new Result(in.symbol, mid, notApplicable, m, null, null, vol30, closeAt);

        List<Bar> h4 = in.h4 == null ? List.of() : Bars.closedOnly(in.h4, in.now);
        Bars.Problem hp = Bars.checkFresh(h4, RuleConfig.H4_MS, in.now);
        ShortTerm.Reading s = null;
        Signal sh;
        if (hp != Bars.Problem.OK) sh = Signal.noData(hp, 0);
        else {
            s = ShortTerm.read(daily, h4);
            switch (s.state) {
                case INSUFFICIENT_DATA:
                    sh = Signal.noData(Bars.Problem.OK, RuleConfig.SHORT_BREAKOUT + 1 - h4.size());
                    break;
                case NO_SIGNAL:
                    sh = Signal.plain(Kind.NO_SIGNAL);
                    break;
                case MISSED_LONG:
                case MISSED_SHORT:
                    sh = new Signal(Kind.MISSED, Bars.Problem.OK, 0,
                            s.state == ShortTerm.State.MISSED_LONG ? Direction.LONG : Direction.SHORT,
                            Market.FUTURES, null, s.stop, s.stopDist);
                    break;
                default:
                    sh = signal(in, Strategy.SHORT, s.direction(), s.stop, s.stopDist, vol30, in.shortDrawdown);
            }
        }
        return new Result(in.symbol, mid, sh, m, s, lt, vol30, closeAt);
    }

    private static Signal signal(Input in, Strategy st, Direction dir, double stop, double dist,
                                 Double vol30, DrawdownLines.Level dd) {
        Market market = Market.of(st, in.symbol, dir);
        if (market == null) {
            return new Signal(Kind.ALT_NO_SHORT, Bars.Problem.OK, 0, dir, null, null, stop, dist);
        }
        Gate.Input g = new Gate.Input();
        g.strategy = st;
        g.direction = dir;
        g.stopDist = dist;
        g.vol30 = vol30;
        g.funding7d = in.funding7d;
        g.eventWithin24h = in.eventWithin24h;
        g.drawdown = dd;
        return new Signal(Kind.SIGNAL, Bars.Problem.OK, 0, dir, market, Gate.decide(g), stop, dist);
    }
}
