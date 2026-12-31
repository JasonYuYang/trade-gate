package tw.tradegate.core.data;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import tw.tradegate.core.Clock;
import tw.tradegate.core.Kv;
import tw.tradegate.rules.RuleConfig;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

/**
 * 每個幣一份快取，加上一份記帳（序號、時鐘差、上次更新的結果、候選名單）。
 *
 * 每次更新開始時領一個遞增的序號，寫入時逐項比序號，所以較早開始的更新蓋不掉較新的結果。
 * 「停止」和寫入用同一把鎖：停止之後保證不會再寫入。
 */
public final class CoinStore {
    private static final Object LOCK = new Object();
    private static final String META = "data.meta", CANDIDATES = "data.candidates", COIN = "data.coin.",
            DAILY = "data.daily.", H4 = "data.h4.";
    /** 手機和幣安的時間差在這以內就用手機的，不必校正。 */
    static final long SKEW_MS = 60_000;
    /** 429 之後等多久；418 是已經被封鎖，等更久。 */
    static final long WAIT_429 = 2 * 60_000, WAIT_418 = 10 * 60_000;

    /** 一次更新的停止旗標。 */
    public static final class Run {
        private boolean cancelled;

        public void cancel() {
            synchronized (LOCK) {
                cancelled = true;
            }
        }

        public boolean cancelled() {
            synchronized (LOCK) {
                return cancelled;
            }
        }
    }

    /** 上一次更新的結果。 */
    public static final class LastRun {
        /** 沒更新過是 null。 */
        public final Refresher.Outcome outcome;
        /** 連時間都讀不到、或被限流時的原因。 */
        public final ErrorKind error;
        public final long at;
        /** 上一次整份跑完的時間；沒有是 0。 */
        public final long doneAt;

        LastRun(Refresher.Outcome outcome, ErrorKind error, long at, long doneAt) {
            this.outcome = outcome;
            this.error = error;
            this.at = at;
            this.doneAt = doneAt;
        }
    }

    private static final class Parsed {
        final String text;
        final Part<List<Candle>> bars;

        Parsed(String text, Part<List<Candle>> bars) {
            this.text = text;
            this.bars = bars;
        }
    }

    private final Kv kv;
    private final Clock clock;
    /** 解析過的 K 棒；存檔內容沒變就不重新解析。 */
    private final Map<String, Parsed> parsed = new HashMap<>();

    public CoinStore(Kv kv, Clock clock) {
        this.kv = kv;
        this.clock = clock;
    }

    // ---- 時間 ----

    /**
     * 判斷用的「現在」：手機和幣安差超過一分鐘時，用幣安的時間。
     * 不會早於上次讀到的幣安時間，免得手機時鐘被往回調後，把更早的那根當成最新。
     */
    public long now() {
        JSONObject m = meta();
        return Math.max(clock.now() + m.optLong("offset"), m.optLong("serverAt"));
    }

    /** 手機時鐘和幣安差多少（幣安減手機）；一分鐘以內是 0。畫面可以提醒使用者時鐘不準。 */
    public long clockOffset() {
        return meta().optLong("offset");
    }

    /**
     * @param before 送出請求前的手機時間
     * @param after  收到回應後的手機時間
     */
    void serverTime(long seq, long server, long before, long after) {
        boolean near = server >= before - SKEW_MS && server <= after + SKEW_MS;
        editMeta(m -> {
            if (seq < m.optLong("timeSeq")) return;
            m.put("timeSeq", seq).put("offset", near ? 0 : server - after).put("serverAt", server);
        });
    }

    // ---- 序號與記帳 ----

    long nextSeq() {
        synchronized (LOCK) {
            long[] seq = new long[1];
            editMeta(m -> m.put("seq", seq[0] = m.optLong("seq") + 1));
            return seq[0];
        }
    }

    /** 剛被限流，現在不要再送請求給幣安。 */
    public boolean limited() {
        long until = meta().optLong("limitedUntil"), now = clock.now();
        // 剩下的時間比最長的等待還久，表示時鐘被往回調過，不能照著等
        return now < until && until - now <= WAIT_418;
    }

    /** 任何幣安請求失敗都可以交給這裡；不是限流就不做事。 */
    public void noteFailure(FetchException e) {
        if (e.kind != ErrorKind.RATE_LIMITED) return;
        long until = clock.now() + (e.code == 418 ? WAIT_418 : WAIT_429);
        editMeta(m -> m.put("limitedUntil", until));
    }

    void finish(long seq, Refresher.Outcome outcome, ErrorKind error, long at) {
        editMeta(m -> {
            if (seq < m.optLong("lastSeq")) return;
            m.put("lastSeq", seq).put("lastOutcome", outcome.name()).put("lastAt", at);
            if (error == null) m.remove("lastError");
            else m.put("lastError", error.name());
            if (outcome == Refresher.Outcome.DONE) m.put("doneAt", at);
        });
    }

    public LastRun lastRun() {
        JSONObject m = meta();
        try {
            return new LastRun(m.has("lastOutcome") ? Refresher.Outcome.valueOf(m.getString("lastOutcome")) : null,
                    m.has("lastError") ? ErrorKind.valueOf(m.getString("lastError")) : null,
                    m.optLong("lastAt"), m.optLong("doneAt"));
        } catch (JSONException | IllegalArgumentException e) {
            return new LastRun(null, null, 0, 0);
        }
    }

    private interface Edit {
        void on(JSONObject o) throws JSONException;
    }

    private JSONObject meta() {
        synchronized (LOCK) {
            String text = kv.get(META);
            try {
                return text == null ? new JSONObject() : new JSONObject(text);
            } catch (JSONException e) {
                return new JSONObject();
            }
        }
    }

    private void editMeta(Edit e) {
        synchronized (LOCK) {
            JSONObject m = meta();
            try {
                e.on(m);
            } catch (JSONException x) {
                throw new IllegalStateException(x);
            }
            kv.put(META, m.toString());
        }
    }

    // ---- 幣 ----

    public CoinData load(String symbol) {
        synchronized (LOCK) {
            return CoinData.fromJson(symbol, kv.get(COIN + symbol),
                    bars(DAILY + symbol, RuleConfig.DAY_MS), bars(H4 + symbol, RuleConfig.H4_MS));
        }
    }

    private Part<List<Candle>> bars(String key, long interval) {
        String text = kv.get(key);
        if (text == null) {
            parsed.remove(key);
            return Part.none();
        }
        Parsed p = parsed.get(key);
        if (p == null || !p.text.equals(text)) {
            p = new Parsed(text, CoinData.barsFromJson(text, interval));
            parsed.put(key, p);
        }
        return p.bars;
    }

    /** @return 被停止就不寫，回 false */
    boolean update(Run run, String symbol, UnaryOperator<CoinData> change) {
        synchronized (LOCK) {
            if (run.cancelled) return false;
            CoinData old = load(symbol), next = change.apply(old);
            try {
                if (next.daily != old.daily) {
                    kv.put(DAILY + symbol, CoinData.barsToJson(next.daily, RuleConfig.DAY_MS));
                }
                if (next.h4 != old.h4) kv.put(H4 + symbol, CoinData.barsToJson(next.h4, RuleConfig.H4_MS));
                kv.put(COIN + symbol, next.toJson());
            } catch (JSONException e) {
                throw new IllegalStateException(e);
            }
            return true;
        }
    }

    /** 幣從清單刪掉後清掉快取，可以隨時重抓。帳本和歷史紀錄不在這裡。 */
    public void forget(String symbol) {
        synchronized (LOCK) {
            for (String key : new String[]{COIN, DAILY, H4}) {
                kv.put(key + symbol, null);
                parsed.remove(key + symbol);
            }
        }
    }

    // ---- 候選名單 ----

    public void saveCandidates(Collection<String> symbols) {
        JSONArray a = new JSONArray();
        for (String s : symbols) a.put(s);
        synchronized (LOCK) {
            kv.put(CANDIDATES, a.toString());
        }
    }

    /** 上次讀到的「正在交易的 USDT 交易對」，給搜尋用；沒讀過是空的。 */
    public List<String> candidates() {
        String text;
        synchronized (LOCK) {
            text = kv.get(CANDIDATES);
        }
        List<String> out = new ArrayList<>();
        if (text == null) return out;
        try {
            JSONArray a = new JSONArray(text);
            for (int i = 0; i < a.length(); i++) out.add(a.getString(i));
            return out;
        } catch (JSONException e) {
            return new ArrayList<>();
        }
    }
}
