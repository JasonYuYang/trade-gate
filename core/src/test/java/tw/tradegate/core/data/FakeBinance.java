package tw.tradegate.core.data;

import org.json.JSONArray;
import org.json.JSONObject;

import tw.tradegate.core.Clock;
import tw.tradegate.core.Http;
import tw.tradegate.rules.RuleConfig;

import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 假的幣安：依網址回和官方格式一樣的內容。合約那幾個是照官方文件寫的，沒有實際回應可以對照。
 */
public final class FakeBinance implements Http {
    public static final long DAY = RuleConfig.DAY_MS, H4 = RuleConfig.H4_MS;

    /** 幣安那邊的時間。 */
    public final Clock server;
    /** 正在交易的交易對與現價。 */
    public final Map<String, String> prices = new LinkedHashMap<>();
    /** 不在交易中的狀態；沒寫的看 prices 有沒有。 */
    public final Map<String, String> statuses = new HashMap<>();
    public final Map<String, String> permissions = new HashMap<>();
    /** 上市到現在有幾根已收盤日線；沒寫就是 1500。 */
    public final Map<String, Integer> history = new HashMap<>();
    /** 每天的 USDT 成交額；沒寫就是 5,000 萬。 */
    public final Map<String, String> volume = new HashMap<>();
    /** 網址含有這段字就回這個；value 是 null 表示連不上。後加的優先。 */
    public final LinkedHashMap<String, Response> override = new LinkedHashMap<>();
    /** 每個請求送出前呼叫。 */
    public Hook hook = url -> { };
    public final List<String> urls = new ArrayList<>();
    public String calendar = "{\"version\":1,\"checkedAt\":\"2026-12-30\",\"coversFrom\":\"2026-01-01T00:00:00Z\","
            + "\"coversUntil\":\"2028-01-01T00:00:00Z\",\"events\":[{\"type\":\"NFP\",\"at\":\"2027-01-08T13:30:00Z\"}]}";

    public interface Hook {
        void before(String url) throws IOException;
    }

    public FakeBinance(Clock server) {
        this.server = server;
        for (String s : RuleConfig.TESTED) prices.put(s, "100.50000000");
    }

    public int count(String part) {
        int n = 0;
        for (String u : urls) if (u.contains(part)) n++;
        return n;
    }

    @Override
    public Response get(String url) throws IOException {
        urls.add(url);
        hook.before(url);
        Response r = null;
        boolean hit = false;
        for (Map.Entry<String, Response> e : override.entrySet()) {
            if (url.contains(e.getKey())) {
                hit = true;
                r = e.getValue();
            }
        }
        if (hit) {
            if (r == null) throw new IOException("offline");
            return r;
        }
        return new Response(200, body(url));
    }

    private String body(String url) {
        String symbol = param(url, "symbol");
        if (url.equals(CalendarStore.URL)) return calendar;
        if (url.contains("/fapi/v1/fundingRate")) return funding(symbol, 21, server.now());
        if (url.contains("/fapi/v1/ticker/price")) return "{\"symbol\":\"" + symbol + "\",\"price\":\"101.20\",\"time\":1}";
        if (url.contains("/fapi/v1/exchangeInfo")) return FUTURES_INFO;
        if (url.contains("/api/v3/time")) return "{\"serverTime\":" + server.now() + "}";
        if (url.contains("/api/v3/ticker/price")) {
            JSONArray a = new JSONArray().put(new JSONObject().put("symbol", "ETHBTC").put("price", "0.03"));
            prices.forEach((s, p) -> a.put(new JSONObject().put("symbol", s).put("price", p)));
            return a.toString();
        }
        if (url.contains("/api/v3/exchangeInfo")) {
            String status = statuses.getOrDefault(symbol, "TRADING");
            return "{\"symbols\":[{\"symbol\":\"" + symbol + "\",\"status\":\"" + status + "\",\"baseAsset\":\""
                    + symbol.substring(0, symbol.length() - 4) + "\",\"quoteAsset\":\"USDT\",\"isSpotTradingAllowed\":true,"
                    + "\"filters\":[{\"filterType\":\"LOT_SIZE\",\"minQty\":\"0.01000000\",\"stepSize\":\"0.01000000\"},"
                    + "{\"filterType\":\"NOTIONAL\",\"minNotional\":\"5.00000000\"}],\"permissionSets\":["
                    + (url.contains("showPermissionSets=false") ? "" : permissions.getOrDefault(symbol, "[\"SPOT\"]"))
                    + "]}]}";
        }
        if (url.contains("/api/v3/klines")) return klines(url, symbol);
        throw new AssertionError("unexpected " + url);
    }

    private String klines(String url, String symbol) {
        long step = url.contains("interval=1d") ? DAY : H4;
        long current = Math.floorDiv(server.now(), step) * step;
        long first = current - step * history.getOrDefault(symbol, 1500);
        String end = param(url, "endTime");
        long last = end == null ? current : Math.min(current, Math.floorDiv(Long.parseLong(end), step) * step);
        int limit = Integer.parseInt(param(url, "limit"));
        JSONArray a = new JSONArray();
        for (long t = Math.max(first, last - step * (limit - 1)); t <= last; t += step) {
            a.put(kline(t, step, 100 + (t / step) % 7, volume.getOrDefault(symbol, "50000000.00000000")));
        }
        return a.toString();
    }

    static JSONArray kline(long open, long step, double close, String quoteVolume) {
        String c = close + "0000000";
        return new JSONArray().put(open).put(c).put((close + 1) + "0000000").put((close - 1) + "0000000").put(c)
                .put("1000.00000000").put(open + step - 1).put(quoteVolume).put(10).put("1.0").put("1.0").put("0");
    }

    /** 由舊到新，最新一筆是 now 之前最近的結算時間。 */
    static String funding(String symbol, int n, long now) {
        long step = 8 * RuleConfig.HOUR_MS, last = Math.floorDiv(now, step) * step;
        JSONArray a = new JSONArray();
        for (int i = n - 1; i >= 0; i--) {
            a.put(new JSONObject().put("symbol", symbol).put("fundingTime", last - i * step + i % 3)
                    .put("fundingRate", "0.00010000").put("markPrice", "34287.54619963"));
        }
        return a.toString();
    }

    static final String FUTURES_INFO = "{\"timezone\":\"UTC\",\"symbols\":[" + futures("BTCUSDT", "0.001", "50") + ","
            + futures("ETHUSDT", "0.001", "20") + "," + futures("XRPUSDT", "0.1", "5") + "]}";

    static String futures(String symbol, String step, String notional) {
        return "{\"symbol\":\"" + symbol + "\",\"contractType\":\"PERPETUAL\",\"status\":\"TRADING\",\"filters\":["
                + "{\"filterType\":\"LOT_SIZE\",\"minQty\":\"" + step + "\",\"maxQty\":\"1000\",\"stepSize\":\"" + step + "\"},"
                + "{\"filterType\":\"MIN_NOTIONAL\",\"notional\":\"" + notional + "\"}]}";
    }

    private static String param(String url, String name) {
        int i = url.indexOf("?" + name + "=");
        if (i < 0) i = url.indexOf("&" + name + "=");
        if (i < 0) return null;
        int from = i + name.length() + 2, to = url.indexOf('&', from);
        return URLDecoder.decode(to < 0 ? url.substring(from) : url.substring(from, to), StandardCharsets.UTF_8);
    }
}
