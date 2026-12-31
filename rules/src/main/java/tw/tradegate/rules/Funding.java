package tw.tradegate.rules;

import java.util.List;

/** 資金費率。讀不到就是 null（未取得），不能當成 0。 */
public final class Funding {
    private Funding() {}

    /**
     * 7 日平均＝最近 21 筆的平均（每 8 小時一筆）。
     *
     * @param rates 由舊到新；任何一筆是 null 或不足 21 筆，就回 null
     */
    public static Double average7d(List<Double> rates) {
        if (rates == null || rates.size() < RuleConfig.FUNDING_COUNT) return null;
        double sum = 0;
        for (int i = rates.size() - RuleConfig.FUNDING_COUNT; i < rates.size(); i++) {
            Double r = rates.get(i);
            if (r == null || r.isNaN() || r.isInfinite()) return null;
            sum += r;
        }
        return sum / RuleConfig.FUNDING_COUNT;
    }
}
