package tw.tradegate.rules;

import java.util.List;

/** 指標。所有視窗都以 end 為最後一根（含），只看 end 和它之前的資料。 */
public final class Indicators {
    private Indicators() {}

    public static double sma(List<Bar> bars, int end, int n) {
        need(end, n);
        double sum = 0;
        for (int i = end - n + 1; i <= end; i++) sum += bars.get(i).close;
        return sum / n;
    }

    public static double highestClose(List<Bar> bars, int end, int n) {
        need(end, n);
        double m = Double.NEGATIVE_INFINITY;
        for (int i = end - n + 1; i <= end; i++) m = Math.max(m, bars.get(i).close);
        return m;
    }

    public static double lowestClose(List<Bar> bars, int end, int n) {
        need(end, n);
        double m = Double.POSITIVE_INFINITY;
        for (int i = end - n + 1; i <= end; i++) m = Math.min(m, bars.get(i).close);
        return m;
    }

    public static double highestHigh(List<Bar> bars, int end, int n) {
        need(end, n);
        double m = Double.NEGATIVE_INFINITY;
        for (int i = end - n + 1; i <= end; i++) m = Math.max(m, bars.get(i).high);
        return m;
    }

    public static double lowestLow(List<Bar> bars, int end, int n) {
        need(end, n);
        double m = Double.POSITIVE_INFINITY;
        for (int i = end - n + 1; i <= end; i++) m = Math.min(m, bars.get(i).low);
        return m;
    }

    /**
     * 年化波動＝最近 n 個日報酬的樣本標準差 × √365。需要 n+1 根。
     * 日報酬用簡單報酬（今收 ÷ 昨收 − 1）。
     */
    public static double annualVol(List<Bar> bars, int end, int n) {
        need(end, n + 1);
        double[] r = new double[n];
        double mean = 0;
        for (int k = 0; k < n; k++) {
            int i = end - n + 1 + k;
            r[k] = bars.get(i).close / bars.get(i - 1).close - 1;
            mean += r[k];
        }
        mean /= n;
        double ss = 0;
        for (double x : r) ss += (x - mean) * (x - mean);
        return Math.sqrt(ss / (n - 1)) * Math.sqrt(RuleConfig.DAYS_PER_YEAR);
    }

    /** end 之前（含）夠不夠 n 根。 */
    public static boolean has(int end, int n) {
        return end - n + 1 >= 0;
    }

    private static void need(int end, int n) {
        if (!has(end, n)) throw new IllegalArgumentException("need " + n + " bars, have " + (end + 1));
    }
}
