package tw.tradegate.rules;

public enum Market {
    SPOT, FUTURES;

    public static boolean isMajor(String symbol) {
        return RuleConfig.MAJORS.contains(symbol);
    }

    /** 這個幣有沒有測過中期規則。沒有的要顯示「未回測」。 */
    public static boolean isTested(String symbol) {
        return RuleConfig.TESTED.contains(symbol);
    }

    /**
     * 這個策略、幣、方向用哪個市場。
     *
     * @return null 表示不做（例如山寨幣做空，或山寨幣的短期與長期）
     */
    public static Market of(Strategy s, String symbol, Direction dir) {
        boolean major = isMajor(symbol);
        switch (s) {
            case MID:
                if (dir == Direction.LONG) return SPOT;
                return major ? FUTURES : null;
            case SHORT:
                return major ? FUTURES : null;
            default:
                return major && dir == Direction.LONG ? SPOT : null;
        }
    }

    /** 來回成本（手續費＋滑價）。 */
    public double cost() {
        return this == SPOT ? RuleConfig.SPOT_COST : RuleConfig.FUTURES_COST;
    }
}
