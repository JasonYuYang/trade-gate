package tw.tradegate.rules;

import java.util.List;

/** 短期規則（4 小時）。方向由日線決定，訊號只認最後一根已收盤的 4 小時棒。 */
public final class ShortTerm {
    private ShortTerm() {}

    public enum State {
        INSUFFICIENT_DATA, NO_SIGNAL, LONG, SHORT,
        /** 訊號出現在前一根，已經過了 1 根，不追。 */
        MISSED_LONG, MISSED_SHORT
    }

    public static final class Reading {
        public final State state;
        public final double close, dailyClose, sma200;
        /** 前 55 根的最高價與最低價，不含最後一根。 */
        public final double high55, low55;
        /** （最近 20 根最高價 ＋ 最低價）÷ 2，含最後一根。 */
        public final double stop, stopDist;

        Reading(State state, double close, double dailyClose, double sma200, double high55, double low55, double stop) {
            this.state = state;
            this.close = close;
            this.dailyClose = dailyClose;
            this.sma200 = sma200;
            this.high55 = high55;
            this.low55 = low55;
            this.stop = stop;
            this.stopDist = Math.abs(close - stop) / close;
        }

        public Direction direction() {
            return state == State.LONG ? Direction.LONG : state == State.SHORT ? Direction.SHORT : null;
        }
    }

    /**
     * @param daily 已收盤、已檢查過的日線
     * @param h4    已收盤、已檢查過的 4 小時線
     */
    public static Reading read(List<Bar> daily, List<Bar> h4) {
        int d = daily.size() - 1, e = h4.size() - 1;
        if (!Indicators.has(d, RuleConfig.SMA_DAYS) || !Indicators.has(e, RuleConfig.SHORT_BREAKOUT + 1)) {
            return new Reading(State.INSUFFICIENT_DATA, Double.NaN, Double.NaN, Double.NaN,
                    Double.NaN, Double.NaN, Double.NaN);
        }
        double dc = daily.get(d).close;
        double sma = Indicators.sma(daily, d, RuleConfig.SMA_DAYS);
        Direction now = breakout(h4, e, dc, sma);
        State s = State.NO_SIGNAL;
        if (now == Direction.LONG) s = State.LONG;
        else if (now == Direction.SHORT) s = State.SHORT;
        else if (Indicators.has(e - 1, RuleConfig.SHORT_BREAKOUT + 1)) {
            Direction prev = breakout(h4, e - 1, dc, sma);
            if (prev == Direction.LONG) s = State.MISSED_LONG;
            else if (prev == Direction.SHORT) s = State.MISSED_SHORT;
        }
        double stop = (Indicators.highestHigh(h4, e, RuleConfig.SHORT_STOP_BARS)
                + Indicators.lowestLow(h4, e, RuleConfig.SHORT_STOP_BARS)) / 2;
        return new Reading(s, h4.get(e).close, dc, sma,
                Indicators.highestHigh(h4, e - 1, RuleConfig.SHORT_BREAKOUT),
                Indicators.lowestLow(h4, e - 1, RuleConfig.SHORT_BREAKOUT), stop);
    }

    private static Direction breakout(List<Bar> h4, int i, double dailyClose, double sma) {
        double c = h4.get(i).close;
        if (dailyClose > sma && c > Indicators.highestHigh(h4, i - 1, RuleConfig.SHORT_BREAKOUT)) return Direction.LONG;
        if (dailyClose < sma && c < Indicators.lowestLow(h4, i - 1, RuleConfig.SHORT_BREAKOUT)) return Direction.SHORT;
        return null;
    }

    /** d < 1% 不開。等於 1% 可以開。 */
    public static boolean stopTooClose(double stopDist) {
        return stopDist < RuleConfig.SHORT_MIN_STOP_DIST;
    }

    /** 每根收盤更新，只往有利方向移。 */
    public static double trailStop(Direction dir, double current, double candidate) {
        return MidTerm.trailStop(dir, current, candidate);
    }
}
