package tw.tradegate.rules;

import java.util.List;

/** 中期規則（日線）。只看傳進來的最後一根已收盤日線和它之前的資料。 */
public final class MidTerm {
    private MidTerm() {}

    public enum State { INSUFFICIENT_DATA, NO_SIGNAL, LONG, SHORT }

    public static final class Reading {
        public final State state;
        /** 最近一根已收盤的收盤價、200 日均線、20 日最高與最低收盤（含當日）。資料不足時是 NaN。 */
        public final double close, sma200, high20, low20;
        /** （20 日最高收盤 ＋ 20 日最低收盤）÷ 2。 */
        public final double stop;
        /** 以收盤價進場的止損距離。 */
        public final double stopDist;

        Reading(State state, double close, double sma200, double high20, double low20) {
            this.state = state;
            this.close = close;
            this.sma200 = sma200;
            this.high20 = high20;
            this.low20 = low20;
            this.stop = (high20 + low20) / 2;
            this.stopDist = Math.abs(close - stop) / close;
        }

        public Direction direction() {
            return state == State.LONG ? Direction.LONG : state == State.SHORT ? Direction.SHORT : null;
        }

        /** 在均線上方（才可能做多）。等於均線時兩邊都不算。 */
        public boolean aboveSma() {
            return close > sma200;
        }

        public boolean belowSma() {
            return close < sma200;
        }
    }

    /** @param daily 已收盤、已檢查過完整性的日線 */
    public static Reading read(List<Bar> daily) {
        return read(daily, daily.size() - 1);
    }

    static Reading read(List<Bar> daily, int end) {
        if (end < 0 || !Indicators.has(end, RuleConfig.SMA_DAYS)) {
            return new Reading(State.INSUFFICIENT_DATA, Double.NaN, Double.NaN, Double.NaN, Double.NaN);
        }
        double c = daily.get(end).close;
        double sma = Indicators.sma(daily, end, RuleConfig.SMA_DAYS);
        double hi = Indicators.highestClose(daily, end, RuleConfig.MID_CHANNEL);
        double lo = Indicators.lowestClose(daily, end, RuleConfig.MID_CHANNEL);
        State s = State.NO_SIGNAL;
        if (c > sma && c >= hi) s = State.LONG;
        else if (c < sma && c <= lo) s = State.SHORT;
        return new Reading(s, c, sma, hi, lo);
    }

    /** 距離太近不開：d < 0.5%。等於 0.5% 可以開。 */
    public static boolean stopTooClose(double stopDist) {
        return stopDist < RuleConfig.MID_MIN_STOP_DIST;
    }

    /**
     * 每天用同一公式更新止損，只能往有利方向移：做多只升不降，做空只降不升。
     *
     * @param candidate 今天的（20 日最高收盤 ＋ 20 日最低收盤）÷ 2
     */
    public static double trailStop(Direction dir, double current, double candidate) {
        return dir == Direction.LONG ? Math.max(current, candidate) : Math.min(current, candidate);
    }

    /**
     * 止損已經在現價不利的那一側（盤整時通道中點會追過現價），掛不出去：要直接出場，不是「把止損移到 X」。
     */
    public static boolean stopAlreadyPassed(Direction dir, double stop, double price) {
        return dir == Direction.LONG ? price <= stop : price >= stop;
    }
}
