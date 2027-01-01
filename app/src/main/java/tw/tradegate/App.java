package tw.tradegate;

import android.content.Context;
import android.os.SystemClock;

import tw.tradegate.core.Clock;
import tw.tradegate.core.Http;
import tw.tradegate.core.Kv;
import tw.tradegate.core.Settings;
import tw.tradegate.core.board.Board;
import tw.tradegate.core.board.Busy;
import tw.tradegate.core.data.CalendarStore;
import tw.tradegate.core.data.CoinStore;
import tw.tradegate.core.data.Snapshot;
import tw.tradegate.core.ledger.Ledger;
import tw.tradegate.core.ledger.Stats;
import tw.tradegate.core.ledger.StopDuty;
import tw.tradegate.core.watch.Watchlist;
import tw.tradegate.rules.Strategy;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

/** 把 core 接到手機上：儲存、時鐘、網路。整個行程共用一份。 */
final class App {
    static final Clock PHONE = System::currentTimeMillis;

    final Kv kv;
    final Clock clock;
    final Http http;
    final CoinStore store;
    final CalendarStore calendar;
    final Settings settings;
    final Busy busy;
    private final long boot;

    private static App instance;

    App(Kv kv, Clock clock, Http http, String bundledEvents, long boot) {
        this.kv = kv;
        this.clock = clock;
        this.http = http;
        this.store = new CoinStore(kv, clock);
        this.calendar = new CalendarStore(kv, bundledEvents);
        this.settings = new Settings(kv);
        this.busy = new Busy(kv);
        this.boot = boot;
    }

    static synchronized App get(Context context) {
        if (instance == null) {
            Context c = context.getApplicationContext();
            instance = new App(new FileKv(new File(c.getFilesDir(), "kv")), PHONE, new Net(), asset(c),
                    android.provider.Settings.Global.getInt(c.getContentResolver(),
                            android.provider.Settings.Global.BOOT_COUNT, 0));
        }
        return instance;
    }

    /** 測試時換成假的。 */
    static synchronized void replace(App app) {
        instance = app;
    }

    private static String asset(Context c) {
        try (InputStream in = c.getAssets().open("events.json")) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return null; // 沒有就是「行事曆未取得」
        }
    }

    Watchlist watchlist() {
        return new Watchlist(kv);
    }

    Ledger ledger() {
        return new Ledger(kv, clock);
    }

    /**
     * 帳本給看板的東西。讀不到、版本太新、或壞掉後使用者還沒確認，都回「讀不到」，
     * 不能當成沒有持倉：那樣會說可開。
     */
    Board.Book book() {
        return book(java.util.Map.of());
    }

    /** @param prices 現價，用來算長期現貨占用多少資金 */
    private Board.Book book(java.util.Map<String, Double> prices) {
        Double equity = settings.equity();
        try {
            Ledger l = ledger();
            if (l.lossUnconfirmed()) return Board.Book.unreadable(equity);
            List<String> coins = watchlist().symbols();
            double risk = settings.risk();
            return new Board.Book(l.holdings(), l.account(equity, prices), l.stats(Strategy.MID, coins, risk).level,
                    l.stats(Strategy.SHORT, coins, risk).level, l.stats(Strategy.LONG_TERM, coins, risk).level,
                    l.exposures(), l.soldByRule());
        } catch (RuntimeException e) {
            android.util.Log.w("trade-gate", "ledger unreadable", e);
            return Board.Book.unreadable(equity);
        }
    }

    /** 今天的看板。只讀手機上存的，不連網路；要在背景執行緒呼叫（要解析 K 棒）。 */
    Board board() {
        Snapshot snap = Snapshot.load(store, calendar, watchlist().symbols());
        java.util.Map<String, Double> prices = new java.util.HashMap<>();
        for (tw.tradegate.core.data.CoinData c : snap.coins) if (c.price.value != null) prices.put(c.symbol, c.price.value);
        Board b = Board.build(snap, settings, book(prices));
        // 放在這裡：小工具和每一頁都經過，「叫使用者移過止損」和「期限到了沒移」才都記得到。只寫帳本，不會觸發重畫
        if (b.ledgerReadable) {
            try {
                new StopDuty(kv, clock, ledger()).sync(b);
            } catch (RuntimeException e) {
                android.util.Log.w("trade-gate", "stop check failed", e);
            }
        }
        return b;
    }

    Busy.State busyState() {
        return busy.state(SystemClock.elapsedRealtime(), boot);
    }

    long busyBegin() {
        return busy.begin(SystemClock.elapsedRealtime(), boot);
    }
}
