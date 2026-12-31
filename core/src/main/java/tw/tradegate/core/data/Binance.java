package tw.tradegate.core.data;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import tw.tradegate.core.Http;
import tw.tradegate.rules.Bar;
import tw.tradegate.rules.Filters;
import tw.tradegate.rules.RuleConfig;

import java.io.IOException;
import java.io.UnsupportedEncodingException;
import java.math.BigDecimal;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 幣安公開行情，不需要金鑰。
 *
 * symbol 只能是候選名單或觀察清單裡的代號，不能是使用者剛打的字；代號有中文的，進網址前編碼一次。
 * 合約端點照官方文件的格式寫，開發機器在受限地區（451），沒有實際呼叫成功過（D11）。
 */
public final class Binance {
    static final String SPOT = "https://data-api.binance.vision";
    static final String FUTURES = "https://fapi.binance.com";
    /** 日線一頁最多 1,000 根，最後一根通常還沒收盤，所以要再往前補一小頁。 */
    public static final int DAILY_BARS = 1000;
    private static final int PAGE = 1000, EXTRA = 5;
    /** 短期要 200 根，多抓一些不增加請求。 */
    private static final int H4_LIMIT = 250;

    private final Http http;

    public Binance(Http http) {
        this.http = http;
    }

    // ---- 現貨 ----

    public long serverTime() throws FetchException {
        String body = get(SPOT + "/api/v3/time");
        try {
            return Json.time(new JSONObject(body).get("serverTime"));
        } catch (JSONException e) {
            throw FetchException.malformed();
        }
    }

    /**
     * 正在交易的 USDT 交易對與現價：就是新增幣種的候選名單。
     * 一次請求就知道全部的幣還在不在交易。價格壞掉的那個幣，值是 null。
     */
    public Map<String, Double> tradingPrices() throws FetchException {
        String body = get(SPOT + "/api/v3/ticker/price?symbolStatus=TRADING");
        Map<String, Double> out = new LinkedHashMap<>();
        try {
            JSONArray a = new JSONArray(body);
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                String symbol = Json.text(o, "symbol");
                if (!symbol.endsWith("USDT") || symbol.length() == 4) continue;
                Double price = null;
                try {
                    price = Json.positive(o.get("price"));
                } catch (JSONException ignored) {
                    // 只有這個幣的價格算讀不到
                }
                out.put(symbol, price);
            }
        } catch (JSONException e) {
            throw FetchException.malformed();
        }
        if (out.isEmpty()) throw FetchException.malformed();
        return out;
    }

    /** 狀態與下單限制。沒有這個交易對時是 NOT_FOUND。 */
    public SymbolInfo info(String symbol) throws FetchException {
        return info(symbol, false);
    }

    /** 加上權限群組（多 3 KB）：槓桿代幣和代幣化股票都看這個，新增幣種時才查。 */
    public SymbolInfo infoWithPermissions(String symbol) throws FetchException {
        return info(symbol, true);
    }

    private SymbolInfo info(String symbol, boolean permissions) throws FetchException {
        String body = get(SPOT + "/api/v3/exchangeInfo?symbol=" + encode(symbol)
                + (permissions ? "" : "&showPermissionSets=false"));
        try {
            JSONObject s = only(new JSONObject(body).getJSONArray("symbols"), symbol);
            String status = Json.text(s, "status");
            if (SymbolInfo.TRADING.equals(status) && !s.getBoolean("isSpotTradingAllowed")) status = "NO_SPOT";
            Set<String> sets = new HashSet<>();
            if (permissions) {
                JSONArray outer = s.getJSONArray("permissionSets");
                for (int i = 0; i < outer.length(); i++) {
                    JSONArray inner = outer.getJSONArray(i);
                    for (int j = 0; j < inner.length(); j++) sets.add(inner.getString(j));
                }
                // 查不出是不是槓桿代幣，就不能說它不是
                if (sets.isEmpty()) throw FetchException.malformed();
            }
            return new SymbolInfo(symbol, Json.text(s, "baseAsset"), Json.text(s, "quoteAsset"), status,
                    filters(s, "minNotional"), sets);
        } catch (JSONException e) {
            throw FetchException.malformed();
        }
    }

    private static JSONObject only(JSONArray symbols, String symbol) throws JSONException {
        for (int i = 0; i < symbols.length(); i++) {
            JSONObject s = symbols.getJSONObject(i);
            if (symbol.equals(s.optString("symbol"))) return s;
        }
        throw new JSONException("symbol missing");
    }

    /** @return 缺任何一個數字就是 null */
    private static Filters filters(JSONObject symbol, String notionalField) {
        try {
            BigDecimal step = null, minQty = null, notional = null;
            JSONArray a = symbol.getJSONArray("filters");
            for (int i = 0; i < a.length(); i++) {
                JSONObject f = a.getJSONObject(i);
                String type = f.optString("filterType");
                if ("LOT_SIZE".equals(type)) {
                    step = Json.decimal(f.get("stepSize"));
                    minQty = Json.decimal(f.get("minQty"));
                } else if ("NOTIONAL".equals(type) || "MIN_NOTIONAL".equals(type)) {
                    notional = Json.decimal(f.get(notionalField));
                }
            }
            return filters(step, minQty, notional);
        } catch (JSONException e) {
            return null;
        }
    }

    static Filters filters(BigDecimal step, BigDecimal minQty, BigDecimal notional) {
        if (step == null || minQty == null || notional == null
                || step.signum() <= 0 || minQty.signum() < 0 || notional.signum() < 0) return null;
        return new Filters(step, minQty, notional);
    }

    /**
     * 已收盤的日線，由舊到新；上市夠久就一定有 1,000 根以上。
     *
     * @param now 送出請求之前的時間（用幣安的時間，不是手機的）
     */
    public List<Candle> daily(String symbol, long now) throws FetchException {
        List<Candle> page = klines(symbol, "1d", RuleConfig.DAY_MS, PAGE, 0);
        List<Candle> closed = Candle.closedOnly(page, RuleConfig.DAY_MS, now);
        if (page.size() < PAGE || closed.size() >= DAILY_BARS) return closed;
        List<Candle> all = new ArrayList<>(
                klines(symbol, "1d", RuleConfig.DAY_MS, EXTRA, page.get(0).bar.openTime - 1));
        all.addAll(closed);
        return all;
    }

    /** 已收盤的日線，只要最近幾根（新增前檢查用，一個請求）。 */
    public List<Candle> recentDaily(String symbol, int count, long now) throws FetchException {
        return Candle.closedOnly(klines(symbol, "1d", RuleConfig.DAY_MS, count + 1, 0), RuleConfig.DAY_MS, now);
    }

    public List<Candle> h4(String symbol, long now) throws FetchException {
        return Candle.closedOnly(klines(symbol, "4h", RuleConfig.H4_MS, H4_LIMIT, 0), RuleConfig.H4_MS, now);
    }

    /** 缺口、重複留給 Bars.check 判斷；這裡只擋讀不懂的內容。 */
    private List<Candle> klines(String symbol, String name, long interval, int limit, long endTime)
            throws FetchException {
        String body = get(SPOT + "/api/v3/klines?symbol=" + encode(symbol) + "&interval=" + name
                + "&limit=" + limit + (endTime > 0 ? "&endTime=" + endTime : ""));
        try {
            JSONArray a = new JSONArray(body);
            List<Candle> out = new ArrayList<>(a.length());
            for (int i = 0; i < a.length(); i++) {
                JSONArray k = a.getJSONArray(i);
                long open = Json.time(k.get(0)), close = Json.time(k.get(6));
                if (close <= open || close >= open + interval) throw FetchException.malformed();
                out.add(new Candle(new Bar(open, Json.positive(k.get(1)), Json.positive(k.get(2)),
                        Json.positive(k.get(3)), Json.positive(k.get(4)), close), Json.notNegative(k.get(7))));
            }
            return out;
        } catch (JSONException e) {
            throw FetchException.malformed();
        }
    }

    // ---- USDⓈ-M 永續 ----

    /** 最近 21 筆已結算的資金費率，由舊到新。不是最近 7 天的 21 筆就算讀不到。 */
    public List<FundingRate> funding(String symbol, long now) throws FetchException {
        String body = get(FUTURES + "/fapi/v1/fundingRate?symbol=" + encode(symbol)
                + "&limit=" + RuleConfig.FUNDING_COUNT);
        List<FundingRate> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(body);
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                if (!symbol.equals(o.optString("symbol"))) throw FetchException.malformed();
                out.add(new FundingRate(Json.time(o.get("fundingTime")),
                        Json.decimal(o.get("fundingRate")).doubleValue()));
            }
        } catch (JSONException e) {
            throw FetchException.malformed();
        }
        if (FundingRate.average7d(out, now) == null) throw FetchException.malformed();
        return out;
    }

    public double futuresPrice(String symbol) throws FetchException {
        String body = get(FUTURES + "/fapi/v1/ticker/price?symbol=" + encode(symbol));
        try {
            JSONObject o = new JSONObject(body);
            if (!symbol.equals(o.optString("symbol"))) throw FetchException.malformed();
            return Json.positive(o.get("price"));
        } catch (JSONException e) {
            throw FetchException.malformed();
        }
    }

    /**
     * 合約的下單限制。這個端點不能只查一個幣，整份很大，所以一天最多抓一次，只留要的幣。
     *
     * @return 沒有這個合約就沒有這個 key；有但數字不完整時值是 null
     */
    public Map<String, Filters> futuresFilters(Collection<String> symbols) throws FetchException {
        String body = get(FUTURES + "/fapi/v1/exchangeInfo");
        Map<String, Filters> out = new HashMap<>();
        try {
            JSONArray a = new JSONObject(body).getJSONArray("symbols");
            for (int i = 0; i < a.length(); i++) {
                JSONObject s = a.getJSONObject(i);
                String symbol = s.optString("symbol");
                if (symbols.contains(symbol)) out.put(symbol, filters(s, "notional"));
            }
        } catch (JSONException e) {
            throw FetchException.malformed();
        }
        return out;
    }

    // ---- 共用 ----

    private String get(String url) throws FetchException {
        return get(http, url);
    }

    static String get(Http http, String url) throws FetchException {
        Http.Response r;
        try {
            r = http.get(url);
        } catch (IOException e) {
            throw new FetchException(ErrorKind.OFFLINE, 0);
        }
        if (r.code == 200) {
            if (r.body == null) throw FetchException.malformed();
            return r.body;
        }
        throw new FetchException(kind(r), r.code);
    }

    private static ErrorKind kind(Http.Response r) {
        switch (r.code) {
            case 451:
            case 403:
                return ErrorKind.REGION_BLOCKED;
            case 429:
            case 418:
                return ErrorKind.RATE_LIMITED;
            case 400:
                try {
                    if (new JSONObject(r.body == null ? "" : r.body).optInt("code") == -1121) {
                        return ErrorKind.NOT_FOUND;
                    }
                } catch (JSONException ignored) {
                    // 不是幣安的錯誤格式，當成一般錯誤
                }
                return ErrorKind.SERVER;
            default:
                return ErrorKind.SERVER;
        }
    }

    private static String encode(String symbol) {
        try {
            return URLEncoder.encode(symbol, "UTF-8");
        } catch (UnsupportedEncodingException e) {
            throw new AssertionError(e); // UTF-8 一定有
        }
    }
}
