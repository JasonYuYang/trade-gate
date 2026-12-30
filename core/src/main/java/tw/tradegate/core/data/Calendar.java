package tw.tradegate.core.data;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import tw.tradegate.rules.RuleConfig;

import java.time.DateTimeException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** FOMC、CPI、非農的公布時間（repo 的 events.json）。不可變。 */
public final class Calendar {
    public enum Type { FOMC, CPI, NFP }

    public static final class Event {
        public final Type type;
        public final long at;

        Event(Type type, long at) {
            this.type = type;
            this.at = at;
        }
    }

    public final long coversFrom, coversUntil;
    /** 人工核對日期的日子，例如 2026-12-30。 */
    public final String checkedAt;
    /** 由早到晚。 */
    public final List<Event> events;

    private Calendar(long coversFrom, long coversUntil, String checkedAt, List<Event> events) {
        this.coversFrom = coversFrom;
        this.coversUntil = coversUntil;
        this.checkedAt = checkedAt;
        this.events = events;
    }

    /** 有一筆讀不懂就整份不要：少一個事件會變成「今天沒有數據」。 */
    public static Calendar parse(String text) throws FetchException {
        try {
            JSONObject o = new JSONObject(text);
            if (o.getInt("version") != 1) throw FetchException.malformed();
            long from = time(o, "coversFrom"), until = time(o, "coversUntil");
            if (from >= until) throw FetchException.malformed();
            JSONArray a = o.getJSONArray("events");
            List<Event> events = new ArrayList<>();
            for (int i = 0; i < a.length(); i++) {
                JSONObject e = a.getJSONObject(i);
                events.add(new Event(Type.valueOf(Json.text(e, "type")), time(e, "at")));
            }
            events.sort((x, y) -> Long.compare(x.at, y.at));
            return new Calendar(from, until, Json.text(o, "checkedAt"), Collections.unmodifiableList(events));
        } catch (JSONException | DateTimeException | IllegalArgumentException e) {
            throw FetchException.malformed();
        }
    }

    private static long time(JSONObject o, String key) throws JSONException {
        return Instant.parse(Json.text(o, key)).toEpochMilli();
    }

    /** 從現在起 24 小時內（含）有沒有數據；已公布的不算。行事曆沒有完整涵蓋這段時間就是 null。 */
    public Boolean eventWithin24h(long now) {
        long end = now + RuleConfig.EVENT_WINDOW_MS;
        if (now < coversFrom || end > coversUntil) return null;
        Event e = next(now);
        return e != null && e.at <= end;
    }

    /** 下一個還沒公布的數據；沒有，或現在不在涵蓋範圍內，就是 null。 */
    public Event next(long now) {
        if (now < coversFrom || now > coversUntil) return null;
        for (Event e : events) if (e.at >= now) return e;
        return null;
    }
}
