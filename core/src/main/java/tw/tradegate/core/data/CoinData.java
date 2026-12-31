package tw.tradegate.core.data;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import tw.tradegate.rules.Bar;
import tw.tradegate.rules.CoinCheck;
import tw.tradegate.rules.Filters;
import tw.tradegate.rules.Market;
import tw.tradegate.rules.RuleConfig;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** 一個幣存在手機上的全部資料，每一項各有自己的時間和失敗原因。不可變。 */
public final class CoinData {
    /** 幣安說沒有這個交易對時存的狀態。 */
    public static final String NOT_LISTED = "NOT_LISTED";

    /** 為什麼這個幣現在不能產生訊號。 */
    public enum Block {
        NONE,
        /** 從來沒確認過狀態。 */
        NEVER_LOADED,
        /** 這根日線收盤之後還沒確認過它是否仍在交易，不沿用舊訊號。 */
        STATUS_UNCONFIRMED,
        /** 幣安已經沒有這個交易對（下架或改名）。 */
        NOT_LISTED,
        /** 還查得到，但不在交易中（暫停、下架中或改名）；原文在 status.value。 */
        NOT_TRADING
    }

    public final String symbol;
    /** 幣安的狀態原文，或 NOT_LISTED。 */
    public final Part<String> status;
    public final Part<Filters> filters;
    /** 只存已收盤的，由舊到新。 */
    public final Part<List<Candle>> daily, h4;
    public final Part<Double> price;
    /** 以下只有 BTC、ETH 會抓。 */
    public final Part<List<FundingRate>> funding;
    public final Part<Double> futuresPrice;
    public final Part<Filters> futuresFilters;

    private CoinData(String symbol, Part<String> status, Part<Filters> filters, Part<List<Candle>> daily,
                     Part<List<Candle>> h4, Part<Double> price, Part<List<FundingRate>> funding,
                     Part<Double> futuresPrice, Part<Filters> futuresFilters) {
        this.symbol = symbol;
        this.status = status;
        this.filters = filters;
        this.daily = daily;
        this.h4 = h4;
        this.price = price;
        this.funding = funding;
        this.futuresPrice = futuresPrice;
        this.futuresFilters = futuresFilters;
    }

    static CoinData empty(String symbol) {
        return new CoinData(symbol, Part.none(), Part.none(), Part.none(), Part.none(), Part.none(),
                Part.none(), Part.none(), Part.none());
    }

    CoinData withStatus(Part<String> p) {
        return new CoinData(symbol, p, filters, daily, h4, price, funding, futuresPrice, futuresFilters);
    }

    CoinData withFilters(Part<Filters> p) {
        return new CoinData(symbol, status, p, daily, h4, price, funding, futuresPrice, futuresFilters);
    }

    CoinData withDaily(Part<List<Candle>> p) {
        return new CoinData(symbol, status, filters, p, h4, price, funding, futuresPrice, futuresFilters);
    }

    CoinData withH4(Part<List<Candle>> p) {
        return new CoinData(symbol, status, filters, daily, p, price, funding, futuresPrice, futuresFilters);
    }

    CoinData withPrice(Part<Double> p) {
        return new CoinData(symbol, status, filters, daily, h4, p, funding, futuresPrice, futuresFilters);
    }

    CoinData withFunding(Part<List<FundingRate>> p) {
        return new CoinData(symbol, status, filters, daily, h4, price, p, futuresPrice, futuresFilters);
    }

    CoinData withFuturesPrice(Part<Double> p) {
        return new CoinData(symbol, status, filters, daily, h4, price, funding, p, futuresFilters);
    }

    CoinData withFuturesFilters(Part<Filters> p) {
        return new CoinData(symbol, status, filters, daily, h4, price, funding, futuresPrice, p);
    }

    // ---- 給畫面和規則用 ----

    /** 狀態要在最近一根日線收盤之後確認過才算數。 */
    public Block block(long now) {
        if (status.value == null) return Block.NEVER_LOADED;
        if (NOT_LISTED.equals(status.value)) return Block.NOT_LISTED;
        if (!SymbolInfo.TRADING.equals(status.value)) return Block.NOT_TRADING;
        long lastClose = Math.floorDiv(now, RuleConfig.DAY_MS) * RuleConfig.DAY_MS;
        return status.fetchedAt < lastClose ? Block.STATUS_UNCONFIRMED : Block.NONE;
    }

    public List<Bar> dailyBars() {
        return daily.value == null ? null : Candle.bars(daily.value);
    }

    /** 7 日平均資金費率；沒有、太舊或不連續時是 null（未取得）。 */
    public Double funding7d(long now) {
        return FundingRate.average7d(funding.value, now);
    }

    /**
     * 規則引擎的輸入。不能產生訊號的幣不給 K 棒，CoinCheck 會回 NO_DATA；原因看 block()。
     * 回撤等級由帳本決定，呼叫的人自己填。
     */
    public CoinCheck.Input input(long now, Boolean eventWithin24h) {
        CoinCheck.Input in = new CoinCheck.Input();
        in.symbol = symbol;
        in.now = now;
        in.eventWithin24h = eventWithin24h;
        in.funding7d = funding7d(now);
        if (block(now) == Block.NONE) {
            in.daily = dailyBars();
            in.h4 = h4.value == null ? null : Candle.bars(h4.value);
        }
        return in;
    }

    static boolean usesFutures(String symbol) {
        return Market.isMajor(symbol);
    }

    // ---- 存檔 ----

    /** K 棒以外的項目。K 棒大又很少變，另外存，改價格時才不用整份重寫。 */
    String toJson() throws JSONException {
        String text = new JSONObject().put("v", 1).put("symbol", symbol)
                .put("status", status.write(TEXT)).put("filters", filters.write(FILTERS))
                .put("price", price.write(NUMBER)).put("funding", funding.write(FUNDING))
                .put("fPrice", futuresPrice.write(NUMBER)).put("fFilters", futuresFilters.write(FILTERS)).toString();
        if (text == null) throw new JSONException("cannot serialize");
        return text;
    }

    /** 快取壞掉就當成沒有，重抓就好；這裡沒有使用者自己填的東西。 */
    static CoinData fromJson(String symbol, String text, Part<List<Candle>> daily, Part<List<Candle>> h4) {
        CoinData empty = empty(symbol).withDaily(daily).withH4(h4);
        if (text == null) return empty;
        try {
            JSONObject o = new JSONObject(text);
            if (o.optInt("v") != 1 || !symbol.equals(o.optString("symbol"))) return empty;
            return new CoinData(symbol, Part.read(o.optJSONObject("status"), TEXT),
                    Part.read(o.optJSONObject("filters"), FILTERS), daily, h4,
                    Part.read(o.optJSONObject("price"), NUMBER), Part.read(o.optJSONObject("funding"), FUNDING),
                    Part.read(o.optJSONObject("fPrice"), NUMBER), Part.read(o.optJSONObject("fFilters"), FILTERS));
        } catch (JSONException e) {
            return empty;
        }
    }

    static String barsToJson(Part<List<Candle>> bars, long interval) throws JSONException {
        String text = bars.write(candles(interval)).toString();
        if (text == null) throw new JSONException("cannot serialize");
        return text;
    }

    static Part<List<Candle>> barsFromJson(String text, long interval) {
        try {
            return Part.read(text == null ? null : new JSONObject(text), candles(interval));
        } catch (JSONException e) {
            return Part.none();
        }
    }

    private static final Part.Codec<String> TEXT = new Part.Codec<>() {
        @Override
        public Object write(String v) {
            return v;
        }

        @Override
        public String read(Object o) throws JSONException {
            if (!(o instanceof String)) throw new JSONException("not text");
            return (String) o;
        }
    };

    private static final Part.Codec<Double> NUMBER = new Part.Codec<>() {
        @Override
        public Object write(Double v) {
            return v;
        }

        @Override
        public Double read(Object o) throws JSONException {
            if (!(o instanceof Number)) throw new JSONException("not a number");
            return ((Number) o).doubleValue();
        }
    };

    private static final Part.Codec<Filters> FILTERS = new Part.Codec<>() {
        @Override
        public Object write(Filters f) {
            return new JSONArray().put(f.stepSize.toPlainString()).put(f.minQty.toPlainString())
                    .put(f.minNotional.toPlainString());
        }

        @Override
        public Filters read(Object o) throws JSONException {
            JSONArray a = array(o);
            Filters f = Binance.filters(Json.decimal(a.get(0)), Json.decimal(a.get(1)), Json.decimal(a.get(2)));
            if (f == null) throw new JSONException("bad filters");
            return f;
        }
    };

    private static final Part.Codec<List<FundingRate>> FUNDING = new Part.Codec<>() {
        @Override
        public Object write(List<FundingRate> v) throws JSONException {
            JSONArray a = new JSONArray();
            for (FundingRate f : v) a.put(new JSONArray().put(f.time).put(f.rate));
            return a;
        }

        @Override
        public List<FundingRate> read(Object o) throws JSONException {
            JSONArray a = array(o);
            List<FundingRate> out = new ArrayList<>();
            for (int i = 0; i < a.length(); i++) {
                JSONArray f = a.getJSONArray(i);
                out.add(new FundingRate(f.getLong(0), Json.number(f, 1)));
            }
            return Collections.unmodifiableList(out);
        }
    };

    /** 每根存 [開盤時間, 開, 高, 低, 收, 成交額]；收盤時間不是整個週期時才多存一格。 */
    private static Part.Codec<List<Candle>> candles(long interval) {
        return new Part.Codec<>() {
            @Override
            public Object write(List<Candle> v) throws JSONException {
                JSONArray a = new JSONArray();
                for (Candle c : v) {
                    Bar b = c.bar;
                    JSONArray k = new JSONArray().put(b.openTime).put(b.open).put(b.high).put(b.low).put(b.close)
                            .put(c.quoteVolume);
                    if (b.closeTime != b.openTime + interval - 1) k.put(b.closeTime);
                    a.put(k);
                }
                return a;
            }

            @Override
            public List<Candle> read(Object o) throws JSONException {
                JSONArray a = array(o);
                List<Candle> out = new ArrayList<>(a.length());
                for (int i = 0; i < a.length(); i++) {
                    JSONArray k = a.getJSONArray(i);
                    long open = k.getLong(0);
                    long close = k.length() > 6 ? k.getLong(6) : open + interval - 1;
                    out.add(new Candle(new Bar(open, Json.number(k, 1), Json.number(k, 2), Json.number(k, 3),
                            Json.number(k, 4), close), Json.number(k, 5)));
                }
                return Collections.unmodifiableList(out);
            }
        };
    }

    private static JSONArray array(Object o) throws JSONException {
        if (!(o instanceof JSONArray)) throw new JSONException("not an array");
        return (JSONArray) o;
    }
}
