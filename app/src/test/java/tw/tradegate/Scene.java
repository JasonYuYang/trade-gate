package tw.tradegate;

import org.json.JSONArray;

import tw.tradegate.core.Fakes;
import tw.tradegate.core.Holding;
import tw.tradegate.core.Http;
import tw.tradegate.core.Settings;
import tw.tradegate.core.board.Board;
import tw.tradegate.core.board.Busy;
import tw.tradegate.core.data.CalendarStore;
import tw.tradegate.core.data.CoinStore;
import tw.tradegate.core.data.FakeBinance;
import tw.tradegate.core.data.Refresher;
import tw.tradegate.core.data.Snapshot;
import tw.tradegate.rules.Allocator;
import tw.tradegate.rules.Direction;
import tw.tradegate.rules.DrawdownLines;
import tw.tradegate.rules.Market;
import tw.tradegate.rules.Strategy;

import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/** 用假的幣安走一遍真的更新流程，做出各種狀態的看板。 */
final class Scene {
    static final ZoneId TAIPEI = ZoneId.of("Asia/Taipei");
    /** 台北 12/30 08:02。 */
    static final long NOW = Instant.parse("2026-12-30T00:02:00Z").toEpochMilli();
    static final long DAY = FakeBinance.DAY, LAST = Math.floorDiv(NOW, DAY) * DAY - DAY;
    static final String[] EIGHT = {"BTCUSDT", "ETHUSDT", "SOLUSDT", "BNBUSDT", "SUIUSDT", "XRPUSDT", "DOGEUSDT", "AVAXUSDT"};

    final Fakes.FakeClock clock = new Fakes.FakeClock();
    final Fakes.MemoryKv kv = new Fakes.MemoryKv();
    final FakeBinance fake = new FakeBinance(clock);
    final Settings settings = new Settings(kv);
    final Set<String> up = new TreeSet<>(), down = new TreeSet<>();
    final List<Holding> holdings = new ArrayList<>();
    final CoinStore store = new CoinStore(kv, clock);
    final CalendarStore calendar = new CalendarStore(kv);
    List<String> symbols = List.of(EIGHT);

    Scene() {
        clock.now = NOW;
        settings.setEquity(100_000.0);
        fake.override.put("/fapi/v1/ticker/price", new Http.Response(200, "{\"symbol\":\"BTCUSDT\",\"price\":\"97\",\"time\":1}"));
    }

    /** 緩漲、最後一天突破。 */
    Scene up(String... s) {
        for (String x : s) {
            up.add(x);
            fake.prices.put(x, "103");
        }
        return this;
    }

    /** 緩跌、最後一天跌破。 */
    Scene down(String... s) {
        for (String x : s) {
            down.add(x);
            fake.prices.put(x, "97");
        }
        return this;
    }

    Scene coins(String... s) {
        symbols = List.of(s);
        for (String x : s) fake.prices.putIfAbsent(x, "100.5");
        return this;
    }

    /** 十天前進場。 */
    Scene hold(String symbol, Strategy st, Direction d, double stop) {
        holdings.add(new Holding("id" + holdings.size(), symbol, st, d == Direction.LONG ? Market.SPOT : Market.FUTURES,
                d, 100, 1, stop, st == Strategy.LONG_TERM ? 0 : 0.005, 100, NOW - 10 * DAY, NOW - 10 * DAY));
        return this;
    }

    /** 長期現貨，標成自己長抱。 */
    Scene keep(String symbol) {
        holdings.add(new Holding("id" + holdings.size(), symbol, Strategy.LONG_TERM, Market.SPOT, Direction.LONG, 100, 1,
                Double.NaN, 0, 100, NOW - 10 * DAY, NOW - 10 * DAY, tw.tradegate.core.Keep.OWN));
        return this;
    }

    Http http() {
        return url -> {
            Http.Response r = fake.get(url);
            if (r.code != 200 || !url.contains("/klines")) return r;
            String symbol = url.replaceAll(".*symbol=([^&]+).*", "$1");
            int sign = up.contains(symbol) ? 1 : down.contains(symbol) ? -1 : 0;
            if (sign == 0) return r;
            try {
                JSONArray a = new JSONArray(r.body);
                for (int i = 0; i < a.length(); i++) {
                    JSONArray k = a.getJSONArray(i);
                    long open = k.getLong(0);
                    double c = 100 * Math.pow(1.001, sign * (open - LAST) / (double) DAY) * (open >= LAST ? 1 + sign * 0.03 : 1);
                    k.put(1, "" + c).put(2, "" + c * 1.001).put(3, "" + c * 0.999).put(4, "" + c);
                }
                return new Http.Response(200, a.toString());
            } catch (org.json.JSONException e) {
                throw new AssertionError(e);
            }
        };
    }

    Scene refresh() {
        new Refresher(store, calendar, http(), clock).refresh(symbols, clock.now + 300_000, new CoinStore.Run());
        return this;
    }

    Scene offline() {
        fake.override.put("http", null);
        return this;
    }

    Scene later(long ms) {
        clock.now += ms;
        return this;
    }

    Board board() {
        Allocator.Account a = new Allocator.Account();
        a.equity = settings.equity();
        for (Holding h : holdings) {
            a.openRisk += h.risk;
            a.cashUsed += h.cashUsed;
            a.heldSymbols.add(h.symbol);
        }
        return Board.build(Snapshot.load(store, calendar, symbols), settings, new Board.Book(holdings, a,
                DrawdownLines.Level.NORMAL, DrawdownLines.Level.NORMAL, DrawdownLines.Level.NORMAL));
    }

    Face.Source source(Busy.State busy) {
        return new Face.Source(board(), busy, TAIPEI, store.lastRun().error, store.now());
    }

    Face.Source source() {
        return source(Busy.State.IDLE);
    }

    // ---- 常用的狀態 ----

    static Scene normal() {
        return new Scene().up("SOLUSDT", "XRPUSDT").down("BTCUSDT", "SUIUSDT").refresh();
    }

    /** 三個要動手的（其中一個有兩筆），加上可開的和沒回測的。 */
    static Scene held() {
        return new Scene().coins("BTCUSDT", "ETHUSDT", "SOLUSDT", "BNBUSDT", "PEPEUSDT", "XRPUSDT", "DOGEUSDT")
                .up("SOLUSDT", "BNBUSDT", "PEPEUSDT", "ETHUSDT", "DOGEUSDT").down("BTCUSDT")
                .hold("SOLUSDT", Strategy.MID, Direction.LONG, 90)
                .hold("BTCUSDT", Strategy.SHORT, Direction.SHORT, 97.1)
                .hold("BTCUSDT", Strategy.MID, Direction.SHORT, 110)
                .hold("ETHUSDT", Strategy.LONG_TERM, Direction.LONG, Double.NaN)
                .hold("DOGEUSDT", Strategy.MID, Direction.LONG, 90)
                .refresh();
    }

    /** 昨天的資料，今天還沒更新。 */
    static Scene stale() {
        return held().later(DAY);
    }

    static Scene failed() {
        return normal().later(DAY).offline().refresh();
    }

    static Scene empty() {
        return new Scene();
    }

    static Scene emptyFailed() {
        return new Scene().offline().refresh();
    }
}
