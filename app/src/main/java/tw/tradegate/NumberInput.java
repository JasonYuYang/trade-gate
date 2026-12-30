package tw.tradegate;

import tw.tradegate.rules.RuleConfig;

import java.math.BigDecimal;
import java.text.Normalizer;

/** 判斷頁三個欄位的檢查。讀不懂就說原因，不猜使用者的意思。 */
final class NumberInput {
    /** 可以存的值；沒有是 null。 */
    final Double value;
    /** 不能用的原因；可以用是 null。 */
    final String error;
    /** 可以存，但規則會擋下時的提醒；沒有是 null。 */
    final String warning;

    private NumberInput(Double value, String error, String warning) {
        this.value = value;
        this.error = error;
        this.warning = warning;
    }

    private static NumberInput error(String s) {
        return new NumberInput(null, s, null);
    }

    /** 總資金可以留白，這時只有判斷，沒有數量。 */
    static NumberInput equity(String typed) {
        if (clean(typed).isEmpty()) return new NumberInput(null, null, null);
        return check(typed, "", "10000", 1_000_000_000_000d, "數字太大了，請確認單位是 USDT。");
    }

    /** 打的是百分比，回傳的是比例：0.5 → 0.005。 */
    static NumberInput risk(String typed) {
        NumberInput n = check(typed, "%", "0.5", 99.99, "風險要小於 100%。");
        if (n.error != null) return n;
        if (n.value < 0.01) return error("風險至少填 0.01%。");
        double v = BigDecimal.valueOf(n.value).movePointLeft(2).doubleValue();
        String w = v > RuleConfig.MID_RISK_CAP ? "超過中期上限 2%，也超過短期上限 1%，都不會開。"
                : v > RuleConfig.SHORT_RISK_CAP ? "超過短期上限 1%，短期不會開。" : null;
        return new NumberInput(v, null, w);
    }

    static NumberInput rewardRisk(String typed) {
        NumberInput n = check(typed, "倍", "2", 100, "盈虧比太大了。可以用的範圍是 2 到 5。");
        if (n.error != null) return n;
        String w = n.value < RuleConfig.MIN_REWARD_RISK || n.value > RuleConfig.MAX_REWARD_RISK
                ? "可以用的範圍是 2 到 5，超出就不開。" : null;
        return new NumberInput(n.value, null, w);
    }

    private static NumberInput check(String typed, String unit, String example, double max, String tooBig) {
        String s = clean(typed);
        if (!unit.isEmpty() && s.endsWith(unit)) s = s.substring(0, s.length() - unit.length()).trim();
        if (s.isEmpty()) return error("請填一個數字，例如 " + example + "。");
        boolean negative = s.startsWith("-");
        if (negative) s = s.substring(1);
        if (s.contains(",")) {
            if (!s.matches("\\d{1,3}(,\\d{3})+(\\.\\d*)?")) return error("逗號只能當千分位，例如 10,000。小數請用句點。");
            s = s.replace(",", "");
        }
        if (!s.matches("[0-9]+\\.?[0-9]*|\\.[0-9]+")) return error("看不懂這個數字，請只填數字，例如 " + example + "。");
        double v = new BigDecimal(s.startsWith(".") ? "0" + s : s).doubleValue();
        if (negative || v == 0) return error("要大於 0。");
        return v > max ? error(tooBig) : new NumberInput(v, null, null);
    }

    /** 全形轉半形（１０，０００ → 10,000），去掉前後空白。 */
    private static String clean(String typed) {
        return Normalizer.normalize(typed == null ? "" : typed, Normalizer.Form.NFKC).trim().replace('\u2212', '-');
    }

    /** 放回欄位裡的寫法：不用科學記號，不加逗號。 */
    static String show(Double v) {
        if (v == null) return "";
        BigDecimal d = BigDecimal.valueOf(v).stripTrailingZeros();
        return d.toPlainString();
    }

    static String showPercent(double v) {
        return BigDecimal.valueOf(v).movePointRight(2).stripTrailingZeros().toPlainString();
    }
}
