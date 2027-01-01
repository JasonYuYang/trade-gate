package tw.tradegate.core.board;

import tw.tradegate.core.Holding;
import tw.tradegate.core.data.Candle;
import tw.tradegate.core.data.CoinData;
import tw.tradegate.rules.Bar;
import tw.tradegate.rules.CoinCheck;
import tw.tradegate.rules.Direction;
import tw.tradegate.rules.MidTerm;
import tw.tradegate.rules.RuleConfig;
import tw.tradegate.rules.Strategy;

import java.math.BigDecimal;
import java.util.List;

/** 一筆持倉今天的止損要怎麼處理。 */
public final class StopAdvice {
    public enum Action {
        /** 長期持倉沒有止損。 */
        NONE,
        /** 價格資料不能用，今天的新止損算不出來。 */
        NO_DATA,
        /** 不用動。 */
        KEEP,
        /** 今天要把止損移到 to。 */
        MOVE,
        /** 新止損已經在現價不利的那一側，掛不出去：直接出場。 */
        EXIT_NOW,
        /** 已收盤的 K 棒碰到過目前的止損：可能已經出場了，要使用者確認。 */
        MAYBE_HIT
    }

    public final Holding holding;
    public final Action action;
    /** MOVE、EXIT_NOW 時是今天算出來的止損；其他是目前的止損。 */
    public final double to;
    /** EXIT_NOW 時是拿來比的那根收盤價，不是現價；其他是 NaN。 */
    public final double close;

    private StopAdvice(Holding holding, Action action, double to) {
        this(holding, action, to, Double.NaN);
    }

    private StopAdvice(Holding holding, Action action, double to, double close) {
        this.close = close;
        this.holding = holding;
        this.action = action;
        this.to = to;
    }

    /**
     * @param check 這個幣今天的判斷
     * @param bars  這個策略用的已收盤 K 棒（中期是日線，短期是 4 小時）；沒有是 null
     */
    static StopAdvice of(Holding h, CoinCheck.Result check, List<Candle> bars) {
        if (h.strategy == Strategy.LONG_TERM) return new StopAdvice(h, Action.NONE, Double.NaN);
        boolean mid = h.strategy == Strategy.MID;
        double candidate, close;
        if (mid && check.mid.kind != CoinCheck.Kind.NO_DATA) {
            candidate = check.midReading.stop;
            close = check.midReading.close;
        } else if (!mid && check.shortReading != null && check.shortTerm.kind != CoinCheck.Kind.NO_DATA) {
            candidate = check.shortReading.stop;
            close = check.shortReading.close;
        } else {
            return new StopAdvice(h, Action.NO_DATA, h.stop);
        }
        if (touched(h, bars, mid ? RuleConfig.DAY_MS : RuleConfig.H4_MS)) return new StopAdvice(h, Action.MAYBE_HIT, h.stop);
        // 進場之後還沒有新的收盤，止損就是進場時那個，不用動
        long lastClose = bars == null || bars.isEmpty() ? 0 : bars.get(bars.size() - 1).bar.closeTime + 1;
        if (lastClose <= h.openedAt) return new StopAdvice(h, Action.KEEP, h.stop);
        double next = MidTerm.trailStop(h.direction, h.stop, candidate);
        if (MidTerm.stopAlreadyPassed(h.direction, next, close)) return new StopAdvice(h, Action.EXIT_NOW, next, close);
        // 使用者照畫面上四捨五入的價格掛單，差一點點不算沒移
        boolean same = Math.abs(next - h.stop) <= h.stop * 1e-4;
        return new StopAdvice(h, same ? Action.KEEP : Action.MOVE, same ? h.stop : next);
    }

    /**
     * 止損設定之後的已收盤 K 棒有沒有碰到它。設定當下那根已經走了一段，
     * 前面的高低點不算數；但早上更新完才掛單很正常，所以容許那根開盤後 4 小時內。
     */
    private static boolean touched(Holding h, List<Candle> bars, long interval) {
        if (bars == null) return false;
        long slack = interval == RuleConfig.DAY_MS ? RuleConfig.H4_MS : RuleConfig.HOUR_MS / 2;
        for (int i = bars.size() - 1; i >= 0; i--) {
            Bar b = bars.get(i).bar;
            if (b.openTime + slack < h.stopSetAt) return false;
            if (h.direction == Direction.LONG ? b.low <= h.stop : b.high >= h.stop) return true;
        }
        return false;
    }

    /**
     * 這個時間之後的已收盤 K 棒最高到過多少；沒有 K 棒是 null。4 小時線沒涵蓋到的（太早，或還沒更新到）用日線補。
     * 跨過這個時間的那一根也算：寧可多問一次，也不要漏掉強平。
     */
    static BigDecimal highSince(CoinData c, long at) {
        double high = 0;
        List<Candle> h4 = bars(c.h4.value), daily = bars(c.daily.value);
        long first = h4.isEmpty() ? Long.MAX_VALUE : h4.get(0).bar.openTime, last = end(h4, RuleConfig.H4_MS);
        for (Candle k : h4) if (k.bar.openTime + RuleConfig.H4_MS > at) high = Math.max(high, k.bar.high);
        for (Candle k : daily) {
            long close = k.bar.openTime + RuleConfig.DAY_MS;
            if (close > at && (k.bar.openTime < first || close > last)) high = Math.max(high, k.bar.high);
        }
        return high == 0 ? null : BigDecimal.valueOf(high);
    }

    /** highSince 看到哪個時間為止；沒有 K 棒是 0。 */
    static long seenUntil(CoinData c) {
        return Math.max(end(bars(c.h4.value), RuleConfig.H4_MS), end(bars(c.daily.value), RuleConfig.DAY_MS));
    }

    private static List<Candle> bars(List<Candle> v) {
        return v == null ? List.of() : v;
    }

    private static long end(List<Candle> v, long interval) {
        return v.isEmpty() ? 0 : v.get(v.size() - 1).bar.openTime + interval;
    }
}
