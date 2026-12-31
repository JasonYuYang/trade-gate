package tw.tradegate.rules;

import java.util.List;

/** 長期規則（現貨，只買）。四條線各自保存開關。 */
public final class LongTerm {
    private LongTerm() {}

    public enum Advice { HOLD, ADJUST, SELL_ALL }

    public static final class Reading {
        /** 對應 RuleConfig.LONG_LINES；資料不夠判斷的線維持關。 */
        public final boolean[] on;
        public final int onCount;
        /** 90 日年化波動；不足 91 根時是 null。 */
        public final Double vol90;
        /** 目標占比；波動算不出來時是 null。 */
        public final Double target;
        /** 下一根日線收盤低於這個價，第一條線會關（目標變小）；沒有開著的線是 null。 */
        public final Double reduceBelow;
        /** 下一根日線收盤低於這個價，開著的線會全部關（目標變 0，要賣光）；沒有開著的線是 null。 */
        public final Double sellBelow;

        Reading(boolean[] on, Double vol90, Double reduceBelow, Double sellBelow) {
            this.reduceBelow = reduceBelow;
            this.sellBelow = sellBelow;
            this.on = on;
            int n = 0;
            for (boolean b : on) if (b) n++;
            this.onCount = n;
            this.vol90 = vol90;
            this.target = vol90 == null ? null : targetShare(n, vol90);
        }
    }

    /**
     * 一條線在一根新收盤後的狀態。
     * 關 → 開：C > 前 N 日最高收盤（不含當日）。開 → 關：C < 前 N/2 日最低收盤（不含當日）。
     * 資料不夠看前 N 日時維持原狀。
     */
    public static boolean step(boolean on, List<Bar> daily, int end, int n) {
        double c = daily.get(end).close;
        if (!on) {
            return Indicators.has(end - 1, n) && c > Indicators.highestClose(daily, end - 1, n);
        }
        return !(Indicators.has(end - 1, n / 2) && c < Indicators.lowestClose(daily, end - 1, n / 2));
    }

    /** 從全部關開始，逐日走到最後一根，得到四條線現在的開關。 */
    public static Reading read(List<Bar> daily) {
        int[] lines = RuleConfig.LONG_LINES;
        boolean[] on = new boolean[lines.length];
        for (int t = 0; t < daily.size(); t++) {
            for (int k = 0; k < lines.length; k++) on[k] = step(on[k], daily, t, lines[k]);
        }
        int end = daily.size() - 1;
        Double vol = Indicators.has(end, RuleConfig.LONG_VOL_DAYS + 1)
                ? Indicators.annualVol(daily, end, RuleConfig.LONG_VOL_DAYS) : null;
        // 開著的線一定看過前 N 日，所以前 N/2 日也夠；下一根收盤時，視窗包含今天這根
        Double first = null, last = null;
        for (int k = 0; k < lines.length; k++) {
            if (!on[k]) continue;
            double low = Indicators.lowestClose(daily, end, lines[k] / 2);
            first = first == null ? low : Math.max(first, low);
            last = last == null ? low : Math.min(last, low);
        }
        return new Reading(on, vol, first, last);
    }

    /** 每幣目標占比 ＝ 50% × 開啟數 ÷ 4 × min(1, 25% ÷ 90 日年化波動)。 */
    public static double targetShare(int onCount, double vol90) {
        double scale = vol90 <= 0 ? 1 : Math.min(1, RuleConfig.LONG_TARGET_VOL / vol90);
        return RuleConfig.LONG_MAX_SHARE * onCount / RuleConfig.LONG_LINES.length * scale;
    }

    /** 偏離目標超過 20%（相對值）才提示調整；目標為 0 而仍有持倉，直接提示賣出。 */
    public static Advice advise(double actualShare, double target) {
        if (target <= 0) return actualShare > 0 ? Advice.SELL_ALL : Advice.HOLD;
        return Math.abs(actualShare - target) / target > RuleConfig.LONG_REBALANCE_BAND ? Advice.ADJUST : Advice.HOLD;
    }
}
