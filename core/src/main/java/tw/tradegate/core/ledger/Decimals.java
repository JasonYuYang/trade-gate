package tw.tradegate.core.ledger;

import java.math.BigDecimal;
import java.math.MathContext;
import java.util.regex.Pattern;

/**
 * 帳本的數字用十進位，不用 double：0.1 + 0.2 的誤差會讓「剛好等於停手線」「剛好不賺不賠」判斷錯。
 * 存檔用字串，因為手機和電腦上的 org.json 讀小數的型別不同。
 */
final class Decimals {
    /** 只有除法和連乘的權益曲線會用到，其他都是精確值。 */
    static final MathContext MC = MathContext.DECIMAL128;
    private static final int MAX_DIGITS = 20, MAX_SCALE = 40;
    /** 不收科學記號：「1e999999999」展開會用光記憶體。 */
    private static final Pattern PLAIN = Pattern.compile("[0-9]{1,20}(\\.[0-9]{1,40})?");

    private Decimals() {}

    /** 去掉尾端的零，讓同一個數字只有一種寫法。不是合理的正數就丟例外。 */
    static BigDecimal positive(BigDecimal v, String name) {
        if (v == null) throw new LedgerException(LedgerException.Code.MISSING_FIELD, name);
        if (v.signum() <= 0 || (long) v.precision() - v.scale() > MAX_DIGITS || v.scale() > MAX_SCALE) {
            throw new LedgerException(LedgerException.Code.BAD_NUMBER, name);
        }
        BigDecimal s = v.stripTrailingZeros();
        return s.scale() < 0 ? s.setScale(0) : s;
    }

    /** 小到存檔寫不下的也不收，不然存進去就讀不回來。 */
    static double positive(double v, String name) {
        if (!(v > 0) || Double.isInfinite(v)) throw new LedgerException(LedgerException.Code.BAD_NUMBER, name);
        positive(BigDecimal.valueOf(v), name);
        return v;
    }

    static BigDecimal parse(String text, String name) {
        if (!PLAIN.matcher(text).matches()) throw new LedgerException(LedgerException.Code.BAD_NUMBER, name);
        return positive(new BigDecimal(text), name);
    }
}
