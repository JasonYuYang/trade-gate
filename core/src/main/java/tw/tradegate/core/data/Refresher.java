package tw.tradegate.core.data;

import tw.tradegate.core.Clock;
import tw.tradegate.core.Http;
import tw.tradegate.rules.Bar;
import tw.tradegate.rules.Bars;
import tw.tradegate.rules.Filters;
import tw.tradegate.rules.RuleConfig;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

/**
 * 更新一輪：只抓該更新的，抓到一項就存一項。一次一個請求，不並行，免得被限流。
 *
 * 順序是現貨（中期只靠這些）、行事曆、合約：合約端點連不上時，不會拖累主要的判斷。
 */
public final class Refresher {
    public enum Outcome {
        /** 全部跑完（個別的幣仍可能失敗，看各項的 error）。 */
        DONE,
        /** 時間到了，剩下的下次再抓。 */
        DEADLINE,
        /** 被限流，停下來。 */
        RATE_LIMITED,
        CANCELLED,
        /** 連幣安的時間都讀不到，沒辦法判斷哪根收盤了。 */
        FAILED
    }

    public static final class Result {
        public final Outcome outcome;
        /** FAILED、RATE_LIMITED 時的原因，否則 null。 */
        public final ErrorKind error;
        /** 有任何一項沒抓到的幣。 */
        public final List<String> failed;

        Result(Outcome outcome, ErrorKind error, Collection<String> failed) {
            this.outcome = outcome;
            this.error = error;
            this.failed = new ArrayList<>(failed);
        }
    }

    /** 連按 ↻ 時，這麼短的時間內不重抓價格。 */
    static final long PRICE_MS = 60_000;

    private final CoinStore store;
    private final CalendarStore calendar;
    private final Http http;
    private final Binance api;
    private final Clock clock;

    public Refresher(CoinStore store, CalendarStore calendar, Http http, Clock clock) {
        this.store = store;
        this.calendar = calendar;
        this.http = http;
        this.api = new Binance(http);
        this.clock = clock;
    }

    /**
     * 會擋住執行緒，不能在主執行緒呼叫。
     *
     * @param symbols  觀察清單裡的代號
     * @param deadline 手機時間；到了就不再送新的請求。已經送出的由 Http 自己的逾時限制
     */
    public Result refresh(Collection<String> symbols, long deadline, CoinStore.Run run) {
        return new Round(new LinkedHashSet<>(symbols), deadline, run).go();
    }

    private static final class Stop extends Exception {
        final Outcome outcome;
        final ErrorKind error;

        Stop(Outcome outcome, ErrorKind error) {
            this.outcome = outcome;
            this.error = error;
        }
    }

    private interface Get<T> {
        T get() throws FetchException;
    }

    private interface Pick<T> {
        Part<T> of(CoinData d);
    }

    private interface Put<T> {
        CoinData with(CoinData d, Part<T> p);
    }

    private final class Round {
        final Collection<String> symbols;
        final long deadline, startedAt = clock.now();
        final CoinStore.Run run;
        final LinkedHashSet<String> failed = new LinkedHashSet<>();
        long seq;
        /**
         * 開始時的幣安時間，整輪都用它判斷哪根已收盤。不跟著時鐘走：
         * 寧可晚一輪才看到剛收盤的那根，也不能把還沒收盤的當成已收盤。
         */
        long server;

        Round(Collection<String> symbols, long deadline, CoinStore.Run run) {
            this.symbols = symbols;
            this.deadline = deadline;
            this.run = run;
        }

        Result go() {
            if (run.cancelled()) return new Result(Outcome.CANCELLED, null, failed);
            seq = store.nextSeq();
            Outcome outcome = Outcome.DONE;
            ErrorKind error = null;
            try {
                if (store.limited()) throw new Stop(Outcome.RATE_LIMITED, ErrorKind.RATE_LIMITED);
                readServerTime();
                spot();
                readCalendar();
                futures();
            } catch (Stop s) {
                outcome = s.outcome;
                error = s.error;
            }
            // 被停止的不留紀錄：停止它的人會決定要不要重排
            if (outcome != Outcome.CANCELLED) store.finish(seq, outcome, error, store.now());
            return new Result(outcome, error, failed);
        }

        /** 每個請求都經過這裡：先看要不要停，被限流就整輪停下。 */
        <T> T call(Get<T> get) throws FetchException, Stop {
            if (run.cancelled()) throw new Stop(Outcome.CANCELLED, null);
            long now = clock.now();
            // 時鐘被往回調的話，期限已經沒有意義
            if (now >= deadline || now < startedAt) throw new Stop(Outcome.DEADLINE, null);
            return get.get();
        }

        void stopIfLimited(FetchException e) throws Stop {
            store.noteFailure(e);
            if (e.kind == ErrorKind.RATE_LIMITED) throw new Stop(Outcome.RATE_LIMITED, e.kind);
        }

        void readServerTime() throws Stop {
            for (int attempt = 1; ; attempt++) {
                try {
                    long before = clock.now();
                    server = call(api::serverTime);
                    store.serverTime(seq, server, before, clock.now());
                    return;
                } catch (FetchException e) {
                    stopIfLimited(e);
                    if (attempt == 2) throw new Stop(Outcome.FAILED, e.kind);
                }
            }
        }

        void write(String symbol, UnaryOperator<CoinData> change) throws Stop {
            if (!store.update(run, symbol, change)) throw new Stop(Outcome.CANCELLED, null);
        }

        <T> void ok(String symbol, Pick<T> pick, Put<T> put, T value) throws Stop {
            long at = store.now();
            write(symbol, d -> put.with(d, pick.of(d).ok(value, at, seq)));
        }

        <T> void fail(String symbol, Pick<T> pick, Put<T> put, ErrorKind kind) throws Stop {
            failed.add(symbol);
            long at = store.now();
            write(symbol, d -> put.with(d, pick.of(d).failed(kind, at, seq)));
        }

        /** 抓一項、存一項；失敗只影響這一項。@return 失敗原因，成功是 null */
        <T> ErrorKind fetch(String symbol, Pick<T> pick, Put<T> put, Get<T> get) throws Stop {
            T value;
            try {
                value = call(get);
            } catch (FetchException e) {
                fail(symbol, pick, put, e.kind);
                stopIfLimited(e);
                return e.kind;
            }
            ok(symbol, pick, put, value);
            return null;
        }

        // ---- 現貨 ----

        void spot() throws Stop {
            boolean pricesDue = false;
            for (String s : symbols) {
                CoinData d = store.load(s);
                pricesDue |= d.block(store.now()) != CoinData.Block.NONE || !d.price.fresh(store.now(), PRICE_MS);
            }
            if (pricesDue) prices();
            for (String s : symbols) coin(s);
        }

        /** 一次請求拿到全部的現價和「還在不在交易」。 */
        void prices() throws Stop {
            Map<String, Double> all;
            try {
                all = call(api::tradingPrices);
            } catch (FetchException e) {
                for (String s : symbols) {
                    fail(s, d -> d.status, CoinData::withStatus, e.kind);
                    fail(s, d -> d.price, CoinData::withPrice, e.kind);
                }
                stopIfLimited(e);
                return;
            }
            store.saveCandidates(all.keySet());
            for (String s : symbols) {
                if (all.containsKey(s)) {
                    ok(s, d -> d.status, CoinData::withStatus, SymbolInfo.TRADING);
                    Double price = all.get(s);
                    if (price != null) ok(s, d -> d.price, CoinData::withPrice, price);
                    else fail(s, d -> d.price, CoinData::withPrice, ErrorKind.MALFORMED);
                } else {
                    // 不在名單上：先記成讀不到價格，原因由 info 問清楚
                    fail(s, d -> d.price, CoinData::withPrice, ErrorKind.NOT_FOUND);
                    info(s);
                }
            }
        }

        /** 狀態和下單限制是同一個回應。 */
        void info(String symbol) throws Stop {
            SymbolInfo i;
            try {
                i = call(() -> api.info(symbol));
            } catch (FetchException e) {
                if (e.kind == ErrorKind.NOT_FOUND) {
                    failed.add(symbol);
                    ok(symbol, d -> d.status, CoinData::withStatus, CoinData.NOT_LISTED);
                    return;
                }
                fail(symbol, d -> d.status, CoinData::withStatus, e.kind);
                fail(symbol, d -> d.filters, CoinData::withFilters, e.kind);
                stopIfLimited(e);
                return;
            }
            ok(symbol, d -> d.status, CoinData::withStatus, i.status);
            if (i.filters != null) ok(symbol, d -> d.filters, CoinData::withFilters, i.filters);
            else fail(symbol, d -> d.filters, CoinData::withFilters, ErrorKind.MALFORMED);
        }

        void coin(String s) throws Stop {
            CoinData.Block block = store.load(s).block(store.now());
            // 沒在交易就不會有新的 K 棒，不用抓
            if (block == CoinData.Block.NOT_LISTED || block == CoinData.Block.NOT_TRADING) return;
            if (barsDue(store.load(s).daily, RuleConfig.DAY_MS)) {
                fetch(s, d -> d.daily, CoinData::withDaily, () -> usable(api.daily(s, server), store.load(s).daily));
            }
            if (CoinData.usesFutures(s) && barsDue(store.load(s).h4, RuleConfig.H4_MS)) {
                fetch(s, d -> d.h4, CoinData::withH4, () -> usable(api.h4(s, server), store.load(s).h4));
            }
            // 名單那個請求失敗時，改用單獨查詢確認它還在交易
            if (block != CoinData.Block.NONE || !store.load(s).filters.fresh(store.now(), RuleConfig.DAY_MS)) info(s);
        }

        /** 今天剛上市的幣沒有已收盤的 K 棒，是正常的；但本來有、現在變成空的就是回應有問題。 */
        List<Candle> usable(List<Candle> bars, Part<List<Candle>> old) throws FetchException {
            if (bars.isEmpty() && old.value != null && !old.value.isEmpty()) throw FetchException.malformed();
            return bars;
        }

        /** 應該又收盤一根了，或存著的有缺漏，才需要重抓。 */
        boolean barsDue(Part<List<Candle>> p, long interval) {
            if (p.value == null) return true;
            List<Bar> bars = Candle.bars(p.value);
            return Bars.checkFresh(bars, interval, server) != Bars.Problem.OK;
        }

        // ---- 行事曆與合約 ----

        void readCalendar() throws Stop {
            if (!calendar.due(store.now())) return;
            try {
                call(() -> {
                    calendar.refresh(http, store.now());
                    return null;
                });
            } catch (FetchException ignored) {
                // 沿用舊的；沒有涵蓋到就會是 null，畫面會說「無法判斷」。
            }
        }

        void futures() throws Stop {
            List<String> majors = new ArrayList<>();
            for (String s : symbols) if (CoinData.usesFutures(s)) majors.add(s);
            // 地區限制是整個端點的事：問過一次就好，其他項目直接記同樣的原因
            boolean blocked = false;
            for (String s : majors) {
                if (FundingRate.due(store.load(s).funding.value, server)) {
                    blocked |= fetch(s, d -> d.funding, CoinData::withFunding,
                            blocked ? Round::regionBlocked : () -> api.funding(s, server)) == ErrorKind.REGION_BLOCKED;
                }
                if (!store.load(s).futuresPrice.fresh(store.now(), PRICE_MS)) {
                    blocked |= fetch(s, d -> d.futuresPrice, CoinData::withFuturesPrice,
                            blocked ? Round::regionBlocked : () -> api.futuresPrice(s)) == ErrorKind.REGION_BLOCKED;
                }
            }
            futuresFilters(majors, blocked);
        }

        static <T> T regionBlocked() throws FetchException {
            throw new FetchException(ErrorKind.REGION_BLOCKED, 0);
        }

        /** 整份很大，一天最多成功抓一次，一次更新全部的幣。 */
        void futuresFilters(List<String> majors, boolean blocked) throws Stop {
            List<String> due = new ArrayList<>();
            for (String s : majors) {
                if (!store.load(s).futuresFilters.fresh(store.now(), RuleConfig.DAY_MS)) due.add(s);
            }
            if (due.isEmpty()) return;
            Map<String, Filters> all;
            try {
                all = call(blocked ? Round::regionBlocked : () -> api.futuresFilters(due));
            } catch (FetchException e) {
                for (String s : due) fail(s, d -> d.futuresFilters, CoinData::withFuturesFilters, e.kind);
                stopIfLimited(e);
                return;
            }
            for (String s : due) {
                Filters f = all.get(s);
                if (f != null) ok(s, d -> d.futuresFilters, CoinData::withFuturesFilters, f);
                else fail(s, d -> d.futuresFilters, CoinData::withFuturesFilters,
                        all.containsKey(s) ? ErrorKind.MALFORMED : ErrorKind.NOT_FOUND);
            }
        }
    }
}
