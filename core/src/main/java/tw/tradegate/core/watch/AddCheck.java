package tw.tradegate.core.watch;

import tw.tradegate.core.data.Binance;
import tw.tradegate.core.data.Candle;
import tw.tradegate.core.data.CoinStore;
import tw.tradegate.core.data.ErrorKind;
import tw.tradegate.core.data.FetchException;
import tw.tradegate.core.data.SymbolInfo;
import tw.tradegate.rules.CoinRules;
import tw.tradegate.rules.Market;
import tw.tradegate.rules.RuleConfig;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;

/** 新增前的檢查。只回結果和數字，怎麼說由畫面決定。會連網，不能在主執行緒呼叫。 */
public final class AddCheck {
    public enum Kind {
        OK,
        /** 幣安現貨沒有這個正在交易的 USDT 交易對。 */
        NOT_FOUND,
        /** 有這個交易對，但不在交易中；原文在 status。 */
        NOT_TRADING,
        /** 在名單上，或最近 90 天價格幾乎不動。 */
        STABLECOIN,
        LEVERAGED,
        /** 代幣化股票或 ETF。 */
        STOCK,
        DUPLICATE,
        /** 已滿 20 個。 */
        LIST_FULL,
        /** 離線、被限流或回應有問題，沒辦法檢查，所以不能加；原因在 error。 */
        CANNOT_CHECK
    }

    public enum WarningKind {
        /** 日線不足 200 根；number 是還差幾天。 */
        SHORT_HISTORY,
        /** 成交額太低；number 是最近（最多）30 天的中位數，USDT。 */
        LOW_VOLUME,
        /** 這個幣沒有回測。 */
        UNTESTED,
        /** 價格跟著別的資產走；text 是它追蹤什麼。 */
        TRACKS
    }

    public static final class Warning {
        public final WarningKind kind;
        /** 沒有數字的警告是 0。 */
        public final double number;
        /** 只有 TRACKS 有，其他是 null。 */
        public final String text;

        Warning(WarningKind kind, double number, String text) {
            this.kind = kind;
            this.number = number;
            this.text = text;
        }
    }

    public static final class Verdict {
        public final String symbol;
        public final Kind kind;
        /** 只有 CANNOT_CHECK 有。 */
        public final ErrorKind error;
        /** 只有 NOT_TRADING 有：幣安的狀態原文。 */
        public final String status;
        /** 只有 OK 有。 */
        public final List<Warning> warnings;

        private Verdict(String symbol, Kind kind, ErrorKind error, String status, List<Warning> warnings) {
            this.symbol = symbol;
            this.kind = kind;
            this.error = error;
            this.status = status;
            this.warnings = Collections.unmodifiableList(warnings);
        }

        static Verdict of(String symbol, Kind kind) {
            return new Verdict(symbol, kind, null, null, new ArrayList<>());
        }

        public boolean addable() {
            return kind == Kind.OK;
        }
    }

    private final Binance api;
    private final CoinStore store;

    public AddCheck(Binance api, CoinStore store) {
        this.api = api;
        this.store = store;
    }

    /**
     * @param symbol    搜尋結果裡的代號；不在候選名單裡就不會拿去查
     * @param watchlist 目前的清單
     */
    public Verdict check(String symbol, Collection<String> watchlist) {
        if (watchlist.contains(symbol)) return Verdict.of(symbol, Kind.DUPLICATE);
        if (watchlist.size() >= CoinRules.MAX_COINS) return Verdict.of(symbol, Kind.LIST_FULL);
        if (store.limited()) return cannot(symbol, ErrorKind.RATE_LIMITED);
        try {
            return online(symbol);
        } catch (FetchException e) {
            store.noteFailure(e);
            return e.kind == ErrorKind.NOT_FOUND ? Verdict.of(symbol, Kind.NOT_FOUND) : cannot(symbol, e.kind);
        }
    }

    private static Verdict cannot(String symbol, ErrorKind error) {
        return new Verdict(symbol, Kind.CANNOT_CHECK, error, null, new ArrayList<>());
    }

    private Verdict online(String symbol) throws FetchException {
        Collection<String> candidates = store.candidates();
        if (!candidates.contains(symbol)) {
            // 可能是剛上市，也可能還沒抓過名單：抓一次最新的再說沒有
            candidates = api.tradingPrices().keySet();
            store.saveCandidates(candidates);
            if (!candidates.contains(symbol)) return Verdict.of(symbol, Kind.NOT_FOUND);
        }
        String base = Watchlist.base(symbol);
        if (CoinRules.STABLE.contains(base)) return Verdict.of(symbol, Kind.STABLECOIN);
        if (CoinRules.STOCKS.contains(base)) return Verdict.of(symbol, Kind.STOCK);

        SymbolInfo info = api.infoWithPermissions(symbol);
        if (!"USDT".equals(info.quote)) return Verdict.of(symbol, Kind.NOT_FOUND);
        if (info.leveraged()) return Verdict.of(symbol, Kind.LEVERAGED);
        if (info.stock()) return Verdict.of(symbol, Kind.STOCK);
        if (!info.trading()) {
            return new Verdict(symbol, Kind.NOT_TRADING, null, info.status, new ArrayList<>());
        }

        List<Candle> days = api.recentDaily(symbol, RuleConfig.SMA_DAYS, api.serverTime());
        double[] closes = new double[days.size()];
        for (int i = 0; i < closes.length; i++) closes[i] = days.get(i).bar.close;
        if (CoinRules.looksStable(closes)) return Verdict.of(symbol, Kind.STABLECOIN);
        return new Verdict(symbol, Kind.OK, null, null, warnings(symbol, base, days));
    }

    private static List<Warning> warnings(String symbol, String base, List<Candle> days) {
        List<Warning> out = new ArrayList<>();
        int missing = RuleConfig.SMA_DAYS - days.size();
        if (missing > 0) out.add(new Warning(WarningKind.SHORT_HISTORY, missing, null));
        // 今天剛上市、一根都還沒收盤，就沒有成交額可以說
        if (!days.isEmpty()) {
            List<Candle> last = days.subList(Math.max(0, days.size() - CoinRules.VOLUME_DAYS), days.size());
            double[] volumes = new double[last.size()];
            for (int i = 0; i < volumes.length; i++) volumes[i] = last.get(i).quoteVolume;
            double median = CoinRules.median(volumes);
            if (median < CoinRules.LOW_VOLUME_USDT) out.add(new Warning(WarningKind.LOW_VOLUME, median, null));
        }
        if (!Market.isTested(symbol)) out.add(new Warning(WarningKind.UNTESTED, 0, null));
        String tracks = CoinRules.TRACKS.get(base);
        if (tracks != null) out.add(new Warning(WarningKind.TRACKS, 0, tracks));
        return out;
    }
}
