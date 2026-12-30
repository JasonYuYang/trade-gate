package tw.tradegate;

import tw.tradegate.core.Http;
import tw.tradegate.core.Kv;
import tw.tradegate.core.board.Board;
import tw.tradegate.core.data.CoinStore;
import tw.tradegate.core.data.Refresher;
import tw.tradegate.rules.RuleConfig;

import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** 假的幣安和假的儲存，給畫面測試用。幣可以設成突破、跌破或沒有訊號。 */
final class FakeMarket implements Http {
    static final long NOW = Instant.parse("2026-12-30T00:02:00Z").toEpochMilli();
    private static final long DAY = RuleConfig.DAY_MS;

    static final class MemoryKv implements Kv {
        final Map<String, String> map = new ConcurrentHashMap<>();
        volatile boolean full;

        @Override
        public String get(String key) {
            return map.get(key);
        }

        @Override
        public void put(String key, String value) {
            if (full) throw new java.io.UncheckedIOException(new IOException("full"));
            if (value == null) map.remove(key);
            else map.put(key, value);
        }
    }

    final MemoryKv kv = new MemoryKv();
    /** 每個幣的現價水準。 */
    final Map<String, Double> level = new LinkedHashMap<>();
    /** 1 突破、-1 跌破、沒有就是盤整。 */
    final Map<String, Integer> trend = new HashMap<>();
    final Map<String, Integer> history = new HashMap<>();
    final Set<String> delisted = new HashSet<>();
    volatile boolean offline, futuresBlocked;
    volatile long now = NOW;
    final App app = new App(kv, () -> now, this, null, 0);

    FakeMarket() {
        level.put("BTCUSDT", 87_000d);
        level.put("ETHUSDT", 2_950d);
        level.put("SOLUSDT", 124d);
        level.put("BNBUSDT", 840d);
        level.put("SUIUSDT", 1.42);
        level.put("XRPUSDT", 1.87);
        level.put("DOGEUSDT", 0.1234);
        level.put("AVAXUSDT", 12.4);
        level.put("PEPEUSDT", 0.00000412);
        level.put("USDCUSDT", 1d);
        level.put("PENGUUSDT", 0.0089);
        App.replace(app);
    }

    void refresh() {
        new Refresher(app.store, app.calendar, this, app.clock)
                .refresh(app.watchlist().symbols(), now + 300_000, new CoinStore.Run());
    }

    Board.Row row(String symbol) {
        for (Board.Row r : app.board().rows) if (r.symbol().equals(symbol)) return r;
        throw new AssertionError(symbol);
    }

    /** 緩漲或緩跌，最後一天再多走 3%；盤整的上下跳。 */
    private double close(String s, long open) {
        long last = Math.floorDiv(now, DAY) * DAY - DAY;
        double age = (open - last) / (double) DAY, base = level.get(s);
        int t = trend.getOrDefault(s, 0);
        if (t == 0) return base * (1 + 0.01 * (Math.floorMod(open / RuleConfig.H4_MS, 7) - 3));
        return base * Math.pow(1.001, t * age) / (open >= last ? 1 : 1 + t * 0.03);
    }

    @Override
    public Response get(String url) throws IOException {
        if (offline) throw new IOException("offline");
        String s = param(url, "symbol");
        if (url.contains("events.json")) {
            return ok("{\"version\":1,\"checkedAt\":\"2026-12-30\",\"coversFrom\":\"2026-01-01T00:00:00Z\",\"coversUntil\":"
                    + "\"2028-01-01T00:00:00Z\",\"events\":[{\"type\":\"NFP\",\"at\":\"2027-01-08T13:30:00Z\"}]}");
        }
        if (url.contains("fapi")) {
            if (futuresBlocked) return new Response(451, "{}");
            if (url.contains("fundingRate")) return ok(funding(s));
            if (url.contains("ticker")) return ok("{\"symbol\":\"" + s + "\",\"price\":\"" + num(level.get(s)) + "\"}");
            return ok("{\"symbols\":[" + futures("BTCUSDT", "0.001", 50) + "," + futures("ETHUSDT", "0.001", 20) + "]}");
        }
        if (url.contains("/time")) return ok("{\"serverTime\":" + now + "}");
        if (url.contains("ticker/price")) {
            StringBuilder b = new StringBuilder("[");
            for (String k : level.keySet()) {
                if (delisted.contains(k)) continue;
                b.append(b.length() > 1 ? "," : "").append("{\"symbol\":\"").append(k).append("\",\"price\":\"")
                        .append(num(level.get(k))).append("\"}");
            }
            return ok(b + "]");
        }
        if (url.contains("exchangeInfo")) {
            return ok("{\"symbols\":[{\"symbol\":\"" + s + "\",\"status\":\"" + (delisted.contains(s) ? "BREAK" : "TRADING")
                    + "\",\"baseAsset\":\"" + s.substring(0, s.length() - 4) + "\",\"quoteAsset\":\"USDT\","
                    + "\"isSpotTradingAllowed\":true,\"filters\":[{\"filterType\":\"LOT_SIZE\",\"minQty\":\"0.00001\","
                    + "\"stepSize\":\"0.00001\"},{\"filterType\":\"NOTIONAL\",\"minNotional\":\"5\"}],\"permissionSets\":[[\"SPOT\"]]}]}");
        }
        if (url.contains("klines")) return ok(klines(url, s));
        throw new AssertionError(url);
    }

    private String klines(String url, String s) {
        long step = url.contains("interval=1d") ? DAY : RuleConfig.H4_MS;
        long cur = Math.floorDiv(now, step) * step, first = cur - step * history.getOrDefault(s, 1500);
        String end = param(url, "endTime");
        long last = end == null ? cur : Math.floorDiv(Long.parseLong(end), step) * step;
        int limit = Integer.parseInt(param(url, "limit"));
        StringBuilder b = new StringBuilder("[");
        for (long t = Math.max(first, last - step * (limit - 1)); t <= last; t += step) {
            double c = close(s, t);
            b.append(b.length() > 1 ? "," : "").append("[").append(t).append(",\"").append(num(c)).append("\",\"")
                    .append(num(c * 1.001)).append("\",\"").append(num(c * 0.999)).append("\",\"").append(num(c))
                    .append("\",\"1\",").append(t + step - 1).append(",\"").append(s.startsWith("PEP") ? "300000" : "50000000")
                    .append("\",1,\"1\",\"1\",\"0\"]");
        }
        return b + "]";
    }

    private String funding(String s) {
        long step = 8 * RuleConfig.HOUR_MS, last = Math.floorDiv(now, step) * step;
        StringBuilder b = new StringBuilder("[");
        for (int i = 20; i >= 0; i--) {
            b.append(b.length() > 1 ? "," : "").append("{\"symbol\":\"").append(s).append("\",\"fundingTime\":")
                    .append(last - i * step).append(",\"fundingRate\":\"0.000096\"}");
        }
        return b + "]";
    }

    private static String futures(String s, String step, int notional) {
        return "{\"symbol\":\"" + s + "\",\"filters\":[{\"filterType\":\"LOT_SIZE\",\"minQty\":\"" + step + "\",\"stepSize\":\""
                + step + "\"},{\"filterType\":\"MIN_NOTIONAL\",\"notional\":\"" + notional + "\"}]}";
    }

    private static String num(double v) {
        return String.format(Locale.ROOT, "%.12f", v);
    }

    private static Response ok(String s) {
        return new Response(200, s);
    }

    private static String param(String url, String name) {
        for (String p : url.substring(url.indexOf('?') + 1).split("&")) {
            if (p.startsWith(name + "=")) return URLDecoder.decode(p.substring(name.length() + 1), StandardCharsets.UTF_8);
        }
        return null;
    }
}
