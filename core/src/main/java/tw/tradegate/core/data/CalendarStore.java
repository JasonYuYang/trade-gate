package tw.tradegate.core.data;

import tw.tradegate.core.Http;
import tw.tradegate.core.Kv;
import tw.tradegate.rules.RuleConfig;

/** 行事曆的快取。下載失敗時沿用舊的：舊的有自己的涵蓋範圍，超出就會回 null。 */
public final class CalendarStore {
    public static final String URL = "https://raw.githubusercontent.com/JasonYuYang/trade-gate/main/events.json";
    private static final String TEXT = "calendar", AT = "calendar.at";

    private final Kv kv;
    /** 打包在 App 裡的那份；還沒下載過時用。沒有是 null。 */
    private final String bundled;

    public CalendarStore(Kv kv) {
        this(kv, null);
    }

    public CalendarStore(Kv kv, String bundled) {
        this.kv = kv;
        this.bundled = bundled;
    }

    /** 下載到的優先，沒有就用打包的那份；兩份都不能用是 null。 */
    public Calendar calendar() {
        Calendar c = parse(kv.get(TEXT));
        return c != null ? c : parse(bundled);
    }

    private static Calendar parse(String text) {
        if (text == null) return null;
        try {
            return Calendar.parse(text);
        } catch (FetchException e) {
            return null;
        }
    }

    public Boolean eventWithin24h(long now) {
        Calendar c = calendar();
        return c == null ? null : c.eventWithin24h(now);
    }

    public Calendar.Event next(long now) {
        Calendar c = calendar();
        return c == null ? null : c.next(now);
    }

    /** 下載到目前這份的時間；沒有是 0。 */
    public long fetchedAt() {
        try {
            return parse(kv.get(TEXT)) == null ? 0 : Long.parseLong(String.valueOf(kv.get(AT)));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** 一天抓一次就好：日程很少改。 */
    boolean due(long now) {
        long age = now - fetchedAt();
        return age < 0 || age >= RuleConfig.DAY_MS;
    }

    void refresh(Http http, long now) throws FetchException {
        String text = Binance.get(http, URL);
        Calendar.parse(text); // 讀不懂就不存，保留舊的
        kv.put(TEXT, text);
        kv.put(AT, String.valueOf(now));
    }
}
