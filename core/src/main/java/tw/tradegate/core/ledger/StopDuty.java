package tw.tradegate.core.ledger;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import tw.tradegate.core.Clock;
import tw.tradegate.core.Kv;
import tw.tradegate.core.board.Board;
import tw.tradegate.core.board.StopAdvice;
import tw.tradegate.core.data.Candle;
import tw.tradegate.rules.Direction;
import tw.tradegate.rules.RuleConfig;
import tw.tradegate.rules.Strategy;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 「該移止損卻沒移」的檢查。每次算出看板之後呼叫 sync()，重複呼叫沒有副作用。
 *
 * 只有看板真的叫使用者移過，才會有期限：把「移到多少、最晚什麼時候」記下來，期限是這次收盤的下一次收盤
 * （中期看日線、短期看 4 小時線）。期限過了，再用帳本裡止損的時間紀錄檢查那一刻有沒有移好。
 * 手機關機、連不上網、資料是舊的，看板不會說「移到 X」，也就不會有期限，不會誤記。
 */
public final class StopDuty {
    static final String KEY = "ledger.duty";
    /** 離期限不到這麼久才第一次說，來不及移，不算。 */
    static final long NOTICE_MS = RuleConfig.HOUR_MS;
    /** 期限過了還留多久，讓使用者補登早就移好的止損時可以重新檢查。 */
    static final long KEEP_MS = 30 * RuleConfig.DAY_MS;
    /** 畫面上的價格是四捨五入的，照著打不能算沒移。和 StopAdvice 的容許值一樣。 */
    private static final double TOLERANCE = 1e-4;
    private static final Object LOCK = new Object();

    private static final class Duty {
        final String id;
        final BigDecimal required;
        final long dueAt;
        /** 檢查過時止損改過幾次；-1 是還沒檢查。之後補登了新的止損才要再查一次。 */
        int seen;

        Duty(String id, BigDecimal required, long dueAt, int seen) {
            this.id = id;
            this.required = required;
            this.dueAt = dueAt;
            this.seen = seen;
        }
    }

    private final Kv kv;
    private final Clock clock;
    private final Ledger ledger;

    public StopDuty(Kv kv, Clock clock, Ledger ledger) {
        this.kv = kv;
        this.clock = clock;
        this.ledger = ledger;
    }

    /** 這個「移到 X」最晚要在什麼時候做完；不是 MOVE 回 null。 */
    public static Long dueAt(Board.Row r, StopAdvice a) {
        if (a.action != StopAdvice.Action.MOVE) return null;
        boolean mid = a.holding.strategy == Strategy.MID;
        List<Candle> bars = mid ? r.coin.daily.value : r.coin.h4.value;
        if (bars == null || bars.isEmpty()) return null;
        return bars.get(bars.size() - 1).bar.openTime + 2 * (mid ? RuleConfig.DAY_MS : RuleConfig.H4_MS);
    }

    public void sync(Board b) {
        // 看板的時間是校正過的，帳本用手機的；兩邊都過了期限才檢查
        long now = Math.min(b.now, clock.now());
        synchronized (LOCK) {
            List<Duty> all = load();
            boolean changed = false;
            for (Board.Row r : b.rows) {
                for (StopAdvice a : r.stops) {
                    Long due = dueAt(r, a);
                    if (due == null || due - Math.max(b.now, clock.now()) < NOTICE_MS || known(all, a.holding.id, due)) continue;
                    double slack = a.holding.direction == Direction.LONG ? 1 - TOLERANCE : 1 + TOLERANCE;
                    all.add(new Duty(a.holding.id, BigDecimal.valueOf(a.to * slack), due, -1));
                    changed = true;
                }
            }
            if (all.isEmpty()) return;
            Map<String, Trade> trades = new HashMap<>();
            for (Trade t : ledger.trades()) trades.put(t.id, t);
            List<Duty> keep = new ArrayList<>();
            for (Duty d : all) {
                Trade t = trades.get(d.id);
                if (t == null || d.dueAt < now - KEEP_MS) {
                    changed = true;
                    continue;
                }
                keep.add(d);
                if (d.dueAt > now || d.seen == t.stops.size()) continue;
                ledger.checkStopMoved(d.id, d.required, d.dueAt);
                d.seen = t.stops.size();
                changed = true;
            }
            if (changed) save(keep);
        }
    }

    private static boolean known(List<Duty> all, String id, long due) {
        for (Duty d : all) if (d.id.equals(id) && d.dueAt == due) return true;
        return false;
    }

    /** 這份壞掉就當成沒有：頂多少記一次違規，不會誤記。 */
    private List<Duty> load() {
        List<Duty> out = new ArrayList<>();
        String text = kv.get(KEY);
        if (text == null) return out;
        try {
            JSONArray a = new JSONArray(text);
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                out.add(new Duty(o.getString("id"), Decimals.parse(o.getString("need"), "need"), o.getLong("due"), o.getInt("seen")));
            }
            return out;
        } catch (JSONException | LedgerException e) {
            return new ArrayList<>();
        }
    }

    private void save(List<Duty> all) {
        JSONArray a = new JSONArray();
        try {
            for (Duty d : all) {
                a.put(new JSONObject().put("id", d.id).put("need", d.required.toPlainString())
                        .put("due", d.dueAt).put("seen", d.seen));
            }
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
        kv.put(KEY, a.toString());
    }
}
