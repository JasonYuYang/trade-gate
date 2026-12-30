package tw.tradegate.core;

import tw.tradegate.rules.RuleConfig;

/** 使用者自己填的三個數字。存在手機本機，不放主畫面。 */
public final class Settings {
    private static final String EQUITY = "set.equity", RISK = "set.risk", RR = "set.rr";
    /** 盈虧比的預設值：允許範圍 2 到 5 的下緣附近，不代表比較容易走到。 */
    public static final double DEFAULT_REWARD_RISK = 2;

    private final Kv kv;

    public Settings(Kv kv) {
        this.kv = kv;
    }

    /** 總資金（USDT）；還沒填是 null。 */
    public Double equity() {
        Double v = read(EQUITY);
        return v != null && v > 0 ? v : null;
    }

    /** 每筆風險，減半之前的（0.005 表示 0.5%）。 */
    public double risk() {
        Double v = read(RISK);
        return v != null && v > 0 && v < 1 ? v : RuleConfig.DEFAULT_RISK;
    }

    public double rewardRisk() {
        Double v = read(RR);
        return v != null && v > 0 ? v : DEFAULT_REWARD_RISK;
    }

    public void setEquity(Double v) {
        kv.put(EQUITY, v == null ? null : v.toString());
    }

    public void setRisk(double v) {
        kv.put(RISK, Double.toString(v));
    }

    public void setRewardRisk(double v) {
        kv.put(RR, Double.toString(v));
    }

    private Double read(String key) {
        String s = kv.get(key);
        if (s == null) return null;
        try {
            double v = Double.parseDouble(s);
            return Double.isNaN(v) || Double.isInfinite(v) ? null : v;
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
