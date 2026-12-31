package tw.tradegate.core.data;

import tw.tradegate.rules.Funding;
import tw.tradegate.rules.RuleConfig;

import java.util.ArrayList;
import java.util.List;

/** 一筆已結算的資金費率。 */
public final class FundingRate {
    private static final long STEP_MS = 8 * RuleConfig.HOUR_MS;
    /** 結算時間會差幾毫秒到幾秒。 */
    private static final long JITTER_MS = 5 * 60_000L;

    public final long time;
    public final double rate;

    public FundingRate(long time, double rate) {
        this.time = time;
        this.rate = rate;
    }

    /**
     * 7 日平均。最近 21 筆要剛好每 8 小時一筆，而且最新一筆不超過 9 小時前，
     * 否則這 21 筆就不是「最近 7 天」，回 null（未取得）。
     */
    public static Double average7d(List<FundingRate> rates, long now) {
        if (rates == null || rates.size() < RuleConfig.FUNDING_COUNT) return null;
        long age = now - rates.get(rates.size() - 1).time;
        if (age > STEP_MS + RuleConfig.HOUR_MS || age < -JITTER_MS) return null;
        List<Double> values = new ArrayList<>();
        for (int i = rates.size() - RuleConfig.FUNDING_COUNT; i < rates.size(); i++) {
            if (!values.isEmpty()
                    && Math.abs(rates.get(i).time - rates.get(i - 1).time - STEP_MS) > JITTER_MS) return null;
            values.add(rates.get(i).rate);
        }
        return Funding.average7d(values);
    }

    /** 又結算過一筆，或存著的不能用，就該重抓。 */
    static boolean due(List<FundingRate> rates, long now) {
        return average7d(rates, now) == null || now >= rates.get(rates.size() - 1).time + STEP_MS;
    }
}
