package tw.tradegate.core.board;

import tw.tradegate.core.Keep;
import tw.tradegate.core.Holding;
import tw.tradegate.core.Settings;
import tw.tradegate.core.data.Calendar;
import tw.tradegate.core.data.CoinData;
import tw.tradegate.core.data.Part;
import tw.tradegate.core.data.Refresher;
import tw.tradegate.core.data.Snapshot;
import tw.tradegate.core.ledger.Exposure;
import tw.tradegate.rules.Direction;
import tw.tradegate.rules.Allocator;
import tw.tradegate.rules.CoinCheck;
import tw.tradegate.rules.DrawdownLines;
import tw.tradegate.rules.Filters;
import tw.tradegate.rules.Gate;
import tw.tradegate.rules.Limits;
import tw.tradegate.rules.LongTerm;
import tw.tradegate.rules.Market;
import tw.tradegate.rules.Strategy;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * 今天的看板：每個幣的結論、持倉的止損、額度。小工具和 App 都從這裡拿，兩邊的話才會一樣。
 * 只算，不寫任何文字。
 */
public final class Board {
    /** 帳本給的東西；還沒有帳本時用 none()。 */
    public static final class Book {
        public final List<Holding> holdings;
        public final Allocator.Account account;
        public final DrawdownLines.Level mid, shortTerm, longTerm;
        /** 有避險空單的幣，現貨和空單合起來看。 */
        public final Map<String, Exposure> hedged;
        /** false 表示帳本讀不到：其他欄位是空的，但不代表真的沒有持倉。 */
        public final boolean readable;

        public Book(List<Holding> holdings, Allocator.Account account, DrawdownLines.Level mid,
                    DrawdownLines.Level shortTerm, DrawdownLines.Level longTerm) {
            this(holdings, account, mid, shortTerm, longTerm, Map.of());
        }

        public Book(List<Holding> holdings, Allocator.Account account, DrawdownLines.Level mid,
                    DrawdownLines.Level shortTerm, DrawdownLines.Level longTerm, Map<String, Exposure> hedged) {
            this(holdings, account, mid, shortTerm, longTerm, hedged, true);
        }

        private Book(List<Holding> holdings, Allocator.Account account, DrawdownLines.Level mid,
                     DrawdownLines.Level shortTerm, DrawdownLines.Level longTerm, Map<String, Exposure> hedged, boolean readable) {
            this.hedged = hedged;
            this.readable = readable;
            this.holdings = holdings;
            this.account = account;
            this.mid = mid;
            this.shortTerm = shortTerm;
            this.longTerm = longTerm;
        }

        public static Book none(Double equity) {
            return empty(equity, true);
        }

        /** 帳本讀不到：原本可以開的都變成「無法判斷」。 */
        public static Book unreadable(Double equity) {
            return empty(equity, false);
        }

        private static Book empty(Double equity, boolean readable) {
            Allocator.Account a = new Allocator.Account();
            a.equity = equity;
            return new Book(List.of(), a, DrawdownLines.Level.NORMAL, DrawdownLines.Level.NORMAL,
                    DrawdownLines.Level.NORMAL, Map.of(), readable);
        }
    }

    public static final class Row {
        public final CoinData coin;
        public final CoinData.Block block;
        public final CoinCheck.Result check;
        public final Plan mid, shortTerm;
        /** 這個幣的持倉和今天的止損；沒有是空的。 */
        public final List<StopAdvice> stops;
        /** 長期實際占比；沒填總資金或沒有價格是 null。 */
        public final Double longShare;
        /** 其中自己長抱、不照規則的占多少；算不出來是 null。 */
        public final Double ownShare;
        /** 長期要不要調整；算不出來是 null。 */
        public final LongTerm.Advice longAdvice;
        /** 這個幣的避險空單和現貨合計；沒有避險是 null。 */
        public final Exposure hedge;
        /** 避險空單在最近的 K 棒裡碰過什麼；沒有避險是 NONE。 */
        public final Exposure.Touched hedgeTouched;

        Row(CoinData coin, CoinData.Block block, CoinCheck.Result check, Plan mid, Plan shortTerm,
            List<StopAdvice> stops, Double longShare, Double ownShare, LongTerm.Advice longAdvice, Exposure hedge) {
            this.hedge = hedge;
            this.hedgeTouched = hedge == null ? Exposure.Touched.NONE : hedge.touched(at -> StopAdvice.highSince(coin, at));
            this.coin = coin;
            this.block = block;
            this.check = check;
            this.mid = mid;
            this.shortTerm = shortTerm;
            this.stops = stops;
            this.longShare = longShare;
            this.ownShare = ownShare;
            this.longAdvice = longAdvice;
        }

        public String symbol() {
            return coin.symbol;
        }

        public boolean held() {
            return !stops.isEmpty();
        }

        /** 完全不照長期規則：手上全部都是自己長抱，也沒有一筆說「可以買時提醒」。規則不提醒買，也不提醒賣。 */
        public boolean offRule() {
            for (StopAdvice s : stops) if (s.holding.keep == Keep.OWN_BUY) return false;
            return onlyOwn();
        }

        /** 手上的長期現貨全部都是自己長抱（至少一筆）：沒有東西可以叫他賣。 */
        public boolean onlyOwn() {
            return anyOwn() && !anyRule();
        }

        /** 有自己長抱的，也有照規則的。 */
        public boolean mixed() {
            return anyOwn() && anyRule();
        }

        /** 照規則的那部分賣掉之前，要先平掉多少避險；不用是 null。全部平才說全部，不然會拆掉自己長抱那部分的保護。 */
        public Exposure.Close closeFirst() {
            if (hedge == null) return null;
            BigDecimal left = BigDecimal.ZERO;
            for (StopAdvice s : stops) if (s.holding.own) left = left.add(BigDecimal.valueOf(s.holding.qty));
            return hedge.closeFirst(left);
        }

        /** 照規則的有兩筆以上：要先平多少是全部賣掉才需要的量，只賣一筆會少一點。 */
        public boolean manyRule() {
            int n = 0;
            for (StopAdvice s : stops) if (s.holding.strategy == Strategy.LONG_TERM && !s.holding.own) n++;
            return n > 1;
        }

        private boolean anyOwn() {
            for (StopAdvice s : stops) if (s.holding.own) return true;
            return false;
        }

        private boolean anyRule() {
            for (StopAdvice s : stops) if (s.holding.strategy == Strategy.LONG_TERM && !s.holding.own) return true;
            return false;
        }

        /** 持倉都是長期現貨（至少一筆）。 */
        boolean onlyLongTerm() {
            for (StopAdvice s : stops) if (s.holding.strategy != Strategy.LONG_TERM) return false;
            return held();
        }

        /** 手上只有長期現貨，今天又有做空訊號：不管能不能開，都要說結論，不能被「持倉」蓋掉。 */
        public boolean shortToo() {
            Plan p = main();
            return onlyLongTerm() && p.signal.kind == CoinCheck.Kind.SIGNAL && p.signal.direction == Direction.SHORT
                    && (p.slot == null || p.slot.outcome != Allocator.Outcome.ALREADY_HELD);
        }

        /** hedgeTouched 看到哪個時間為止；之後才收盤的還沒看過。 */
        public long hedgeSeenUntil() {
            return StopAdvice.seenUntil(coin);
        }

        /** 避險空單要處理：同一種合約有兩筆、超過現貨、可能已被強平，或漲到自己設的收掉價（包括衝上去又掉回來的）。 */
        public boolean hedgeTrouble() {
            if (hedge == null) return false;
            if (hedge.doubled() != null || hedge.uncovered().signum() > 0) return true;
            if (hedgeTouched != Exposure.Touched.NONE) return true;
            if (coin.price.value == null) return false;
            BigDecimal now = BigDecimal.valueOf(coin.price.value);
            return hedge.dead(now) || hedge.pastPlan(now) || hedge.mergedDead(now);
        }

        /** 要使用者今天動手的持倉。 */
        public boolean needsAction() {
            if (hedgeTrouble()) return true;
            for (StopAdvice s : stops) {
                if (s.action == StopAdvice.Action.MOVE || s.action == StopAdvice.Action.EXIT_NOW
                        || s.action == StopAdvice.Action.MAYBE_HIT) return true;
            }
            return false;
        }

        /** 中期和短期裡比較該先看的那個。 */
        public Plan main() {
            return shortTerm.verdict.compareTo(mid.verdict) < 0 ? shortTerm : mid;
        }
    }

    public enum Freshness {
        /** 從來沒有資料。 */
        EMPTY,
        /** 每個幣都有今天的日線判斷，或明確不能判斷的原因。 */
        FRESH,
        /** 最近一次更新失敗，或至少一個幣還停在舊資料。 */
        STALE
    }

    public final long now;
    /** 照觀察清單順序，也就是優先順序。 */
    public final List<Row> rows;
    public final Freshness freshness;
    /** 最近一次更新沒成功（畫面上要說「更新失敗」）。 */
    public final boolean lastRunFailed;
    /** 畫面上的資料時間：最舊的那個幣的日線讀取時間；沒有是 0。 */
    public final long dataAt;
    /** 中、短期持倉風險合計（進場時的風險%）。 */
    public final double openRisk;
    /** false 時持倉和風險都是未知，不是 0。 */
    public final boolean ledgerReadable;
    /** 持倉筆數（含長期）。 */
    public final int holdingCount;
    /** 長期的停手線；到了就不能再叫人買。 */
    public final DrawdownLines.Level longLevel;
    public final Calendar.Event nextEvent;
    /** null 表示行事曆未取得。 */
    public final Boolean eventWithin24h;

    private Board(long now, List<Row> rows, Freshness freshness, boolean lastRunFailed, long dataAt,
                  double openRisk, boolean ledgerReadable, int holdingCount, DrawdownLines.Level longLevel,
                  Calendar.Event nextEvent, Boolean eventWithin24h) {
        this.longLevel = longLevel;
        this.now = now;
        this.rows = rows;
        this.freshness = freshness;
        this.lastRunFailed = lastRunFailed;
        this.dataAt = dataAt;
        this.openRisk = openRisk;
        this.ledgerReadable = ledgerReadable;
        this.holdingCount = holdingCount;
        this.nextEvent = nextEvent;
        this.eventWithin24h = eventWithin24h;
    }

    /** 小工具的順序：要動手的持倉 → 其他持倉 → 可開 → 其他。同一組照清單順序。 */
    public List<Row> byUrgency() {
        List<Row> out = new ArrayList<>();
        for (int g = 0; g < 4; g++) for (Row r : rows) if (group(r) == g) out.add(r);
        return out;
    }

    private static int group(Row r) {
        if (r.needsAction()) return 0;
        if (r.held()) return 1;
        return r.main().canOpen() ? 2 : 3;
    }

    /** 沒有持倉的幣裡，主要結論是 v 的有幾個；只有長期現貨、又有做空訊號的也算。 */
    public int count(Plan.Verdict v) {
        int n = 0;
        for (Row r : rows) if ((!r.held() || r.shortToo()) && r.main().verdict == v) n++;
        return n;
    }

    public int openCount() {
        return count(Plan.Verdict.OPEN) + count(Plan.Verdict.HALF);
    }

    // ---- 計算 ----

    /** 還沒分配額度的一筆。 */
    private static final class Draft {
        final Strategy strategy;
        final CoinCheck.Signal signal;
        Plan.Verdict verdict;
        List<Limits.Block> blocks = List.of();
        boolean priceMissing, ledgerMissing;
        Double price;
        double risk;
        Allocator.Candidate candidate;
        Allocator.Slot slot;

        Draft(Strategy strategy, CoinCheck.Signal signal) {
            this.strategy = strategy;
            this.signal = signal;
        }

        Plan done() {
            return new Plan(strategy, signal, verdict, blocks, priceMissing, ledgerMissing, price, risk, slot);
        }
    }

    public static Board build(Snapshot snap, Settings settings, Book book) {
        int n = snap.coins.size();
        List<CoinCheck.Result> checks = new ArrayList<>();
        List<Draft> drafts = new ArrayList<>();
        List<Allocator.Candidate> candidates = new ArrayList<>();
        for (CoinData c : snap.coins) {
            CoinCheck.Input in = snap.input(c);
            in.midDrawdown = book.mid;
            in.shortDrawdown = book.shortTerm;
            CoinCheck.Result r = CoinCheck.evaluate(in);
            checks.add(r);
            for (Draft d : new Draft[] {
                    draft(Strategy.MID, r.mid, r.midReading == null ? Double.NaN : r.midReading.close, c, settings, r, book.readable),
                    draft(Strategy.SHORT, r.shortTerm, r.shortReading == null ? Double.NaN : r.shortReading.close, c, settings, r, book.readable)}) {
                drafts.add(d);
                if (d.candidate != null) candidates.add(d.candidate);
            }
        }
        for (Allocator.Slot s : Allocator.allocate(book.account, candidates)) {
            for (Draft d : drafts) {
                if (d.candidate != s.candidate) continue;
                d.slot = s;
                if (s.outcome != Allocator.Outcome.OPEN) d.verdict = Plan.Verdict.NO_OPEN;
            }
        }

        List<Row> rows = new ArrayList<>();
        boolean any = false, stale = false;
        long oldest = 0;
        for (int i = 0; i < n; i++) {
            CoinData c = snap.coins.get(i);
            CoinCheck.Result r = checks.get(i);
            CoinData.Block block = c.block(snap.now);
            List<StopAdvice> stops = new ArrayList<>();
            double longValue = 0, ownValue = 0;
            boolean askBuy = false;
            for (Holding h : book.holdings) {
                if (!h.symbol.equals(c.symbol)) continue;
                stops.add(StopAdvice.of(h, r, h.strategy == Strategy.MID ? c.daily.value : c.h4.value));
                if (h.strategy == Strategy.LONG_TERM && c.price.value != null) longValue += h.qty * c.price.value;
                askBuy |= h.keep == Keep.OWN_BUY;
                if (h.own && c.price.value != null) ownValue += h.qty * c.price.value;
            }
            Double share = null, own = null;
            LongTerm.Advice advice = null;
            if (book.readable && r.longTerm != null && r.longTerm.target != null && settings.equity() != null && c.price.value != null) {
                share = longValue / settings.equity();
                own = ownValue / settings.equity();
                // 占比照全部算，才不會叫抱著很多的人再買
                advice = LongTerm.advise(share, r.longTerm.target);
                // 手上全是自己長抱：不叫他賣；低於目標要不要說可以買，看他選的
                boolean buy = share < r.longTerm.target && askBuy;
                if (ownValue > 0 && ownValue == longValue && !buy) advice = LongTerm.Advice.HOLD;
            }
            rows.add(new Row(c, block, r, drafts.get(2 * i).done(), drafts.get(2 * i + 1).done(),
                    Collections.unmodifiableList(stops), share, own, advice, book.hedged.get(c.symbol)));
            if (c.daily.value != null) {
                any = true;
                oldest = oldest == 0 ? c.daily.fetchedAt : Math.min(oldest, c.daily.fetchedAt);
            }
            boolean gone = block == CoinData.Block.NOT_LISTED || block == CoinData.Block.NOT_TRADING;
            if (!gone && (block != CoinData.Block.NONE || r.dailyCloseAt == 0)) stale = true;
        }
        boolean failed = snap.lastRun != null && snap.lastRun.outcome != null
                && snap.lastRun.outcome != Refresher.Outcome.DONE;
        Freshness f = !any ? Freshness.EMPTY : stale || failed ? Freshness.STALE : Freshness.FRESH;
        return new Board(snap.now, Collections.unmodifiableList(rows), f, failed, oldest, book.account.openRisk,
                book.readable, book.holdings.size(), book.longTerm, snap.nextEvent, snap.eventWithin24h);
    }

    private static Draft draft(Strategy st, CoinCheck.Signal s, double signalClose, CoinData c, Settings set,
                               CoinCheck.Result r, boolean ledgerReadable) {
        Draft d = new Draft(st, s);
        switch (s.kind) {
            case NO_DATA:
                d.verdict = Plan.Verdict.NO_DATA;
                return d;
            case NOT_APPLICABLE:
                d.verdict = Plan.Verdict.NOT_APPLICABLE;
                return d;
            case SIGNAL:
                break;
            default:
                d.verdict = Plan.Verdict.NO_OPEN;
                return d;
        }
        boolean halved = s.gate.decision == Gate.Decision.HALF;
        d.risk = Limits.effectiveRisk(set.risk(), halved);
        // 現價要是這根日線收盤之後讀到的，不然「有沒有離開太遠」沒有意義
        Part<Double> price = s.market == Market.SPOT ? c.price : c.futuresPrice;
        d.price = price.value != null && price.fetchedAt >= r.dailyCloseAt ? price.value : null;
        d.priceMissing = d.price == null;
        Limits.Input li = new Limits.Input();
        li.strategy = st;
        li.risk = set.risk();
        li.rewardRisk = set.rewardRisk();
        li.signalClose = signalClose;
        li.stop = s.stop;
        li.price = d.price;
        d.blocks = Collections.unmodifiableList(Limits.check(li));
        if (s.gate.decision == Gate.Decision.NO_OPEN || !d.blocks.isEmpty()) {
            d.verdict = Plan.Verdict.NO_OPEN;
            return d;
        }
        d.ledgerMissing = !ledgerReadable;
        if (s.gate.decision == Gate.Decision.UNKNOWN || d.priceMissing || d.ledgerMissing) {
            d.verdict = Plan.Verdict.UNKNOWN;
            return d;
        }
        d.verdict = halved ? Plan.Verdict.HALF : Plan.Verdict.OPEN;
        Filters f = (s.market == Market.SPOT ? c.filters : c.futuresFilters).value;
        Allocator.Candidate a = new Allocator.Candidate();
        a.symbol = c.symbol;
        a.strategy = st;
        a.market = s.market;
        a.direction = s.direction;
        a.risk = d.risk;
        a.entry = d.price;
        a.stop = s.stop;
        a.filters = f;
        d.candidate = a;
        return d;
    }
}
