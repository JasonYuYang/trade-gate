package tw.tradegate.core.data;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.math.BigDecimal;
import java.util.regex.Pattern;

/**
 * 嚴格地讀數字：缺欄位、null、NaN、空字串都丟 JSONException，不會變成 0。
 *
 * 手機上的 JSONException 是 checked，JVM 測試用的不是，編譯器不會提醒，所以每個方法都要寫 throws。
 */
final class Json {
    private static final Pattern DECIMAL = Pattern.compile("-?\\d{1,30}(\\.\\d{1,30})?");

    private Json() {}

    /** 幣安的數字是字串（"0.01000000"）。 */
    static BigDecimal decimal(Object v) throws JSONException {
        if (!(v instanceof String) || !DECIMAL.matcher((String) v).matches()) {
            throw new JSONException("not a decimal");
        }
        return new BigDecimal((String) v);
    }

    static double positive(Object v) throws JSONException {
        double d = decimal(v).doubleValue();
        if (!(d > 0)) throw new JSONException("not positive");
        return d;
    }

    static double notNegative(Object v) throws JSONException {
        double d = decimal(v).doubleValue();
        if (d < 0) throw new JSONException("negative");
        return d;
    }

    /** 毫秒時間：一定是正整數。 */
    static long time(Object v) throws JSONException {
        if (!(v instanceof Long || v instanceof Integer) || ((Number) v).longValue() <= 0) {
            throw new JSONException("not a time");
        }
        return ((Number) v).longValue();
    }

    static String text(JSONObject o, String key) throws JSONException {
        Object v = o.get(key);
        if (!(v instanceof String) || ((String) v).isEmpty()) throw new JSONException("not text: " + key);
        return (String) v;
    }

    /** 自己存的 K 棒數字；一定是有限的數。 */
    static double number(JSONArray a, int i) throws JSONException {
        Object v = a.get(i);
        if (!(v instanceof Number)) throw new JSONException("not a number");
        double d = ((Number) v).doubleValue();
        if (Double.isNaN(d) || Double.isInfinite(d)) throw new JSONException("not finite");
        return d;
    }
}
