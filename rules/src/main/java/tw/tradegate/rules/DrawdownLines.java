package tw.tradegate.rules;

/** 各策略的減半線與停手線。 */
public final class DrawdownLines {
    private DrawdownLines() {}

    public enum Level { NORMAL, HALF, STOP }

    /**
     * 中期要不要用較嚴的門檻：觀察清單只有 BTC、ETH（或其中一個），而且每筆風險不超過 0.5%。
     *
     * @param risk 使用者設定的每筆風險，減半之前的
     */
    public static boolean strictMid(java.util.Collection<String> watchlist, double risk) {
        return !watchlist.isEmpty() && RuleConfig.MAJORS.containsAll(watchlist)
                && risk <= RuleConfig.MID_STRICT_MAX_RISK + 1e-12;
    }

    /**
     * @param drawdown   目前回撤（正數，0.13 表示 13%）
     * @param lossStreak 目前連虧筆數
     * @param strictMid  見 strictMid()；只有中期用得到
     */
    public static Level level(Strategy s, double drawdown, int lossStreak, boolean strictMid) {
        double half, stop;
        int maxLosses;
        switch (s) {
            case MID:
                half = strictMid ? RuleConfig.MID_STRICT_HALF_DD : RuleConfig.MID_HALF_DD;
                stop = strictMid ? RuleConfig.MID_STRICT_STOP_DD : RuleConfig.MID_STOP_DD;
                maxLosses = strictMid ? RuleConfig.MID_STRICT_STOP_LOSSES : RuleConfig.MID_STOP_LOSSES;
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
