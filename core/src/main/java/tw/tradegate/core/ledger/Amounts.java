package tw.tradegate.core.ledger;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.Normalizer;
import java.util.regex.Pattern;

/** 使用者打的數字。直接從文字變成十進位，中間不經過 double。 */
public final class Amounts {
    /** 逗號只收千分位的寫法；「0,5」不猜它是 0.5 還是 5。 */
    private static final Pattern NUMBER =
            Pattern.compile("([0-9]{1,20}|[0-9]{1,3}(,[0-9]{3}){1,6})(\\.[0-9]{0,40})?|\\.[0-9]{1,40}");

    private Amounts() {}

    /** 全形數字、逗號、小數點都收。空白回 null；看不懂或不是正數丟 NumberFormatException。 */
    public static BigDecimal parse(String text) {
        String s = Normalizer.normalize(text == null ? "" : text, Normalizer.Form.NFKC).trim();
        if (s.isEmpty()) return null;
        if (!NUMBER.matcher(s).matches()) throw new NumberFormatException(text);
        s = s.replace(",", "");
        BigDecimal v = new BigDecimal(s.endsWith(".") ? s.substring(0, s.length() - 1) : s);
        if (v.signum() <= 0) throw new NumberFormatException(text);
        return v;
    }

    /** 放進輸入框的寫法：沒有逗號、沒有科學記號。 */
    public static String plain(BigDecimal v) {
        return v.signum() == 0 ? "0" : v.stripTrailingZeros().toPlainString();
    }

    public static String plain(double v) {
        return plain(BigDecimal.valueOf(v));
    }

    /**
     * 止損取 6 位有效數字，往進場價的方向取。往外取的話虧損會比算倉位時多一點點，
     * 照計畫開的單就會被誤記成「部位太大」。
     */
    static String stop(double v, boolean up) {
        return plain(new BigDecimal(v).round(new java.math.MathContext(6, up ? RoundingMode.CEILING : RoundingMode.FLOOR)));
    }
}
