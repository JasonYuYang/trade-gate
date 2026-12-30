package tw.tradegate.core.data;

import tw.tradegate.rules.CoinCheck;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;

/** 畫一次畫面要用的全部資料，用同一個「現在」。小工具和 App 都從這裡拿。 */
public final class Snapshot {
    public final long now;
    /** 照清單順序，也就是優先順序。 */
    public final List<CoinData> coins;
    /** null 表示行事曆沒有涵蓋這段時間。 */
    public final Boolean eventWithin24h;
    /** 沒有就是 null。 */
    public final Calendar.Event nextEvent;
    public final CoinStore.LastRun lastRun;

    private Snapshot(long now, List<CoinData> coins, Calendar calendar, CoinStore.LastRun lastRun) {
        this.now = now;
        this.coins = coins;
        this.eventWithin24h = calendar == null ? null : calendar.eventWithin24h(now);
        this.nextEvent = calendar == null ? null : calendar.next(now);
        this.lastRun = lastRun;
    }

    public static Snapshot load(CoinStore store, CalendarStore calendar, Collection<String> symbols) {
        List<CoinData> coins = new ArrayList<>();
        for (String s : symbols) coins.add(store.load(s));
        return new Snapshot(store.now(), Collections.unmodifiableList(coins), calendar.calendar(), store.lastRun());
    }

    public CoinCheck.Input input(CoinData coin) {
        return coin.input(now, eventWithin24h);
    }
}
