package tw.tradegate.rules;

/** 各策略的減半線與停手線。 */
public final class DrawdownLines {
    private DrawdownLines() {}

    public enum Level { NORMAL, HALF, STOP }

    /** 中期回撤線以每筆風險 1% 為準；平均風險較低時按比例縮小，最低為一半；較高時不放大。 */
    public static double midScale(double avgRisk) {
        return Math.max(RuleConfig.MID_DD_MIN_SCALE, Math.min(1, avgRisk / RuleConfig.MID_DD_BASE_RISK));
    }

    /**
     * @param drawdown    目前回撤（正數，0.13 表示 13%）
     * @param lossStreak  目前連虧筆數
     * @param avgRisk     這個策略平均每筆風險（只有中期用得到）
     */
    public static Level level(Strategy s, double drawdown, int lossStreak, double avgRisk) {
        double half, stop;
        int maxLosses;
        switch (s) {
            case MID:
                half = RuleConfig.MID_HALF_DD * midScale(avgRisk);
                stop = RuleConfig.MID_STOP_DD * midScale(avgRisk);
                maxLosses = RuleConfig.MID_STOP_LOSSES;
                break;
            case SHORT:
                half = RuleConfig.SHORT_HALF_DD;
                stop = RuleConfig.SHORT_STOP_DD;
                maxLosses = RuleConfig.SHORT_STOP_LOSSES;
                break;
            default:
                half = RuleConfig.LONG_HALF_DD;
                stop = RuleConfig.LONG_STOP_DD;
                maxLosses = Integer.MAX_VALUE;
        }
        // 「回撤達」含等於；「連虧超過 N 筆」不含等於
        if (drawdown >= stop || lossStreak > maxLosses) return Level.STOP;
        if (drawdown >= half) return Level.HALF;
        return Level.NORMAL;
    }
}
