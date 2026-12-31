package tw.tradegate.core.data;

import org.json.JSONException;
import org.json.JSONObject;

/**
 * 一項資料：值、讀到的時間、最近一次失敗的原因。不可變。
 *
 * 失敗時保留舊值和舊時間，不會把舊資料標成剛讀到。
 * 值和失敗各記一個更新序號：較早開始的更新蓋不掉較晚開始的結果。
 */
public final class Part<T> {
    /** 從來沒讀到過是 null。 */
    public final T value;
    /** 讀到這個值的時間（校正過的 UTC 毫秒）；沒有值是 0。 */
    public final long fetchedAt;
    /** 最近一次嘗試失敗的原因；最近一次成功就是 null。 */
    public final ErrorKind error;
    public final long errorAt;
    private final long valueSeq, trySeq;

    private Part(T value, long fetchedAt, long valueSeq, ErrorKind error, long errorAt, long trySeq) {
        this.value = value;
        this.fetchedAt = fetchedAt;
        this.valueSeq = valueSeq;
        this.error = error;
        this.errorAt = errorAt;
        this.trySeq = trySeq;
    }

    static <T> Part<T> none() {
        return new Part<>(null, 0, 0, null, 0, 0);
    }

    Part<T> ok(T v, long at, long seq) {
        if (seq < valueSeq) return this;
        boolean latest = seq >= trySeq;
        return new Part<>(v, at, seq, latest ? null : error, latest ? 0 : errorAt, Math.max(seq, trySeq));
    }

    Part<T> failed(ErrorKind kind, long at, long seq) {
        return seq < trySeq ? this : new Part<>(value, fetchedAt, valueSeq, kind, at, seq);
    }

    /** 這個值離 now 不超過 maxAge；時間在未來（時鐘被調過）也不算新。 */
    public boolean fresh(long now, long maxAge) {
        return value != null && now >= fetchedAt && now - fetchedAt < maxAge;
    }

    interface Codec<T> {
        Object write(T v) throws JSONException;

        T read(Object o) throws JSONException;
    }

    JSONObject write(Codec<T> c) throws JSONException {
        JSONObject o = new JSONObject();
        if (value != null) o.put("v", c.write(value)).put("at", fetchedAt).put("vs", valueSeq);
        if (error != null) o.put("e", error.name()).put("ea", errorAt);
        return o.put("ts", trySeq);
    }

    /** 存檔壞掉的那一項當成沒有，重抓就好。 */
    static <T> Part<T> read(JSONObject o, Codec<T> c) {
        if (o == null) return none();
        try {
            boolean has = o.has("v");
            ErrorKind e = o.has("e") ? ErrorKind.valueOf(o.getString("e")) : null;
            return new Part<>(has ? c.read(o.get("v")) : null, has ? o.getLong("at") : 0,
                    has ? o.getLong("vs") : 0, e, e == null ? 0 : o.getLong("ea"), o.getLong("ts"));
        } catch (JSONException | IllegalArgumentException e) {
            return none();
        }
    }
}
