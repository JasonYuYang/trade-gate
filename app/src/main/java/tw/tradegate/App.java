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
import tw.tradegate.core.watch.Watchlist;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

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

    /** 帳本給看板的東西。第 5 階段接上真的帳本。 */
    Board.Book book() {
        return Board.Book.none(settings.equity());
    }

    /** 今天的看板。只讀手機上存的，不連網路；要在背景執行緒呼叫（要解析 K 棒）。 */
    Board board() {
        return Board.build(Snapshot.load(store, calendar, watchlist().symbols()), settings, book());
    }

    Busy.State busyState() {
        return busy.state(SystemClock.elapsedRealtime(), boot);
    }

    long busyBegin() {
        return busy.begin(SystemClock.elapsedRealtime(), boot);
    }
}
