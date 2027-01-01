package tw.tradegate.core.ledger;

import tw.tradegate.core.Keep;
import tw.tradegate.core.Clock;
import tw.tradegate.core.Holding;
import tw.tradegate.core.Kv;
import tw.tradegate.core.ledger.LedgerException.Code;
import tw.tradegate.rules.Allocator;
import tw.tradegate.rules.Direction;
import tw.tradegate.rules.DrawdownLines;
import tw.tradegate.rules.Gate;
import tw.tradegate.rules.Limits;
import tw.tradegate.rules.Market;
import tw.tradegate.rules.RuleConfig;
import tw.tradegate.rules.Strategy;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 模擬帳本。
 *
 * - 填錯的（止損在錯的一側、幣不能做）丟 LedgerException，不寫入；違反規則但真的做了的照記，並標違規。
 * - 每個動作都重新從儲存讀，不在記憶體留一份：App 和小工具各有一個 Ledger，留著就會互相蓋掉。
 * - 不看觀察清單：幣從清單刪掉，歷史還在。
 * - 中期和短期一筆就是全進全出；長期現貨和避險空單可以只出一部分，會拆成兩筆。
 */
public final class Ledger {
    static final String KEY = "ledger", BACKUP_KEY = "ledger.broken", ACK_KEY = "ledger.ack";
    /** 西元 2100 年，擋掉把秒或微秒當毫秒之類的時間。 */
    static final long MAX_TIME = 4_102_444_800_000L;
    /** 匯入時容許別支手機的時鐘快這麼多。 */
    static final long IMPORT_SKEW_MS = 5 * 60_000L;
    private static final double EPS = 1e-12;
    /** 同一個程序裡的所有 Ledger 共用，讀、改、寫要一次做完。 */
    private static final Object LOCK = new Object();

    private final Kv kv;
    private final Clock clock;

    public Ledger(Kv kv, Clock clock) {
        this.kv = kv;
        this.clock = clock;
    }

    // ── 讀 ──

    /** 全部的單，照記錄的順序。 */
    public List<Trade> trades() {
        return Collections.unmodifiableList(load().trades);
    }

    /** 沒有這筆就回 null。 */
    public Trade trade(String id) {
        Book b = load();
        int i = b.indexOf(id);
        return i < 0 ? null : b.trades.get(i);
    }

    /** 確認停手的紀錄，舊的在前。 */
    public List<HaltReset> haltResets() {
        return Collections.unmodifiableList(load().resets);
    }

    /** 未結束的單。長期的 stop 是 NaN、risk 是 0。 */
    public List<Holding> holdings() {
        List<Holding> out = new ArrayList<>();
        for (Trade t : load().trades) if (t.isOpen()) out.add(t.holding());
        return out;
    }

    /** 給 Allocator 用。equity 是現在的總資金，還沒填就給 null。 */
    public Allocator.Account account(Double equity) {
        return account(equity, Map.of());
    }

    /** @param prices 現價。長期現貨用現價算占用多少：總資金是現在的價值，拿以前的買進價去扣會對不起來 */
    public Allocator.Account account(Double equity, Map<String, Double> prices) {
        return account(load(), equity, prices);
    }

    /** 補記一天以前的單：現價不是那時候的價格，拿來算會把當時夠的錢說成不夠，而且違規會永久留著。這時改用買進價。 */
    public static Map<String, Double> pricesAt(Map<String, Double> prices, long openedAt, long now) {
        return now - openedAt < RuleConfig.DAY_MS ? prices : Map.of();
    }

    private static Allocator.Account account(Book b, Double equity, Map<String, Double> prices) {
        Allocator.Account a = new Allocator.Account();
        a.equity = equity;
        BigDecimal cash = BigDecimal.ZERO, futures = BigDecimal.ZERO;
        for (Trade t : b.trades) {
            if (!t.isOpen()) continue;
            a.openRisk += t.occupiedRisk();
            Double now = t.strategy == Strategy.LONG_TERM ? prices.get(t.symbol) : null;
            cash = cash.add(now == null ? t.cashUsed() : t.qty.multiply(BigDecimal.valueOf(now)));
            if (t.market == Market.FUTURES) futures = futures.add(t.notional());
            a.heldSymbols.add(t.symbol);
            if (t.strategy == Strategy.LONG_TERM) a.shortAllowed.add(t.symbol);
        }
        for (Hedge h : b.hedges) {
            if (!h.isOpen()) continue;
            cash = cash.add(h.cashUsed());
            futures = futures.add(h.notional());
            a.heldSymbols.add(h.symbol);
        }
        // 已經有中、短期的單，或避險空單超過現貨，就不能再加空
        a.shortAllowed.removeIf(s -> b.exposure(s).uncovered().signum() > 0);
        for (Trade t : b.trades) if (t.isOpen() && t.strategy != Strategy.LONG_TERM) a.shortAllowed.remove(t.symbol);
        a.cashUsed = cash.doubleValue();
        a.futuresNotionalUsed = futures.doubleValue();
        return a;
    }

    /**
     * @param strategy  null 表示全部合計（沒有停手線）
     * @param watchlist 現在的觀察清單，決定中期用哪組門檻
     * @param risk      使用者設定的單筆風險，減半之前
     */
    public Stats stats(Strategy strategy, Collection<String> watchlist, double risk) {
        Book b = load();
        return new Stats(strategy, b.trades, b.resets, watchlist, risk);
    }

    // ── 改 ──

    /** 開一筆。違規記在回傳的 Trade.violations。 */
    public Trade open(OpenRequest q) {
        synchronized (LOCK) {
            Book b = load();
            Trade t = draft(b, q);
            b.trades.add(t);
            save(b);
            return t;
        }
    }

    /** 只檢查、不寫入：回傳的 violations 就是現在記下去會有的違規。不能記的一樣丟例外。 */
    public Trade previewOpen(OpenRequest q) {
        return draft(load(), q);
    }

    private Trade draft(Book b, OpenRequest q) {
        Trade.Fields f = new Trade.Fields();
        f.symbol = symbol(q.symbol);
        f.strategy = need(q.strategy, "strategy");
        f.direction = need(q.direction, "direction");
        f.market = Market.of(f.strategy, f.symbol, f.direction);
        if (f.market == null || (q.market != null && q.market != f.market)) {
            throw new LedgerException(Code.MARKET_NOT_ALLOWED, f.strategy + " " + f.symbol + " " + f.direction);
        }
        f.entry = Decimals.positive(q.entry, "entry");
        f.qty = Decimals.positive(q.qty, "qty");
        f.equity = Decimals.positive(q.equity, "equity");
        f.costRate = Decimals.positive(BigDecimal.valueOf(f.market.cost()), "cost");
        f.openedAt = past(q.openedAt, 1);
        f.note = q.note == null ? "" : q.note;
        f.id = UUID.randomUUID().toString();
        boolean longTerm = f.strategy == Strategy.LONG_TERM;
        if (longTerm) {
            if (q.stop != null) throw new LedgerException(Code.STOP_NOT_APPLICABLE, "long term has no stop");
            f.keep = q.keep;
        } else {
            BigDecimal stop = Decimals.positive(q.stop, "stop");
            if (wrongSide(f.direction, f.entry, stop)) throw new LedgerException(Code.STOP_WRONG_SIDE, "stop");
            f.stops.add(new Trade.StopMove(stop, f.openedAt));
            f.risk = Decimals.positive(Limits.effectiveRisk(q.risk, q.gate == Gate.Decision.HALF), "risk");
            if (q.risk > 1) throw new LedgerException(Code.BAD_NUMBER, "risk");
            f.rewardRisk = Decimals.positive(need(q.rewardRisk, "rewardRisk"), "rewardRisk");
        }
        Trade t = new Trade(f);
        boolean taken = b.coinTaken(t);
        // 長期現貨和做多不並存；避險賺到的幣雖然收得進來，也不能因此放行
        for (Trade o : b.trades) {
            taken |= o.isOpen() && o.symbol.equals(t.symbol) && o.strategy != t.strategy
                    && o.direction == Direction.LONG && t.direction == Direction.LONG;
        }
        if (taken) throw new LedgerException(Code.ALREADY_OPEN, t.symbol);
        for (Violation.Kind k : breaches(q, t, account(b, null, pricesAt(q.prices, f.openedAt, clock.now())))) f.violations.add(new Violation(k, f.openedAt));
        if (t.direction == Direction.SHORT && b.exposure(t.symbol).uncovered().signum() > 0) {
            f.violations.add(new Violation(Violation.Kind.HEDGE_UNCOVERED, f.openedAt));
        }
        return new Trade(f);
    }

    private static List<Violation.Kind> breaches(OpenRequest q, Trade t, Allocator.Account before) {
        List<Violation.Kind> out = new ArrayList<>();
        double equity = t.equity.doubleValue();
        boolean noCash = t.cashUsed().doubleValue() + before.cashUsed > equity * (1 + EPS);
        if (t.strategy == Strategy.LONG_TERM) {
            // 守門、風險額度、盈虧比都是中、短期的規則
            if (noCash) out.add(Violation.Kind.INSUFFICIENT_FUNDS);
            return out;
        }
        if (q.gate == Gate.Decision.NO_OPEN) out.add(Violation.Kind.GATE_NO_OPEN);
        if (q.gate == null || q.gate == Gate.Decision.UNKNOWN) out.add(Violation.Kind.GATE_UNKNOWN);
        if (q.allocation == Allocator.Outcome.STOP_PASSED) out.add(Violation.Kind.STOP_PASSED);

        Limits.Input in = new Limits.Input();
        in.strategy = t.strategy;
        in.risk = q.risk;
        in.rewardRisk = t.rewardRisk;
        in.stop = t.initialStop().doubleValue();
        if (q.signalClose != null) {
            in.signalClose = Decimals.positive(q.signalClose, "signalClose").doubleValue();
            in.price = t.entry.doubleValue();
        }
        List<Limits.Block> blocks = Limits.check(in);
        double risk = t.occupiedRisk();
        if (blocks.contains(Limits.Block.RISK_ABOVE_CAP) || risk > Limits.riskCap(t.strategy) + EPS) {
            out.add(Violation.Kind.RISK_ABOVE_CAP);
        }
        if (before.openRisk + risk > RuleConfig.TOTAL_RISK_CAP + EPS) out.add(Violation.Kind.TOTAL_RISK_ABOVE_CAP);
        else if (q.allocation == Allocator.Outcome.QUOTA_FULL) out.add(Violation.Kind.QUOTA_FULL);

        double notional = t.notional().doubleValue();
        if ((q.computedQty != null && t.qty.compareTo(q.computedQty) > 0) || risk > t.risk
                || notional > equity * RuleConfig.SINGLE_NOTIONAL_CAP * (1 + EPS)) {
            out.add(Violation.Kind.SIZE_ABOVE_COMPUTED);
        }
        if (t.market == Market.FUTURES
                && before.futuresNotionalUsed + notional > equity * RuleConfig.TOTAL_NOTIONAL_CAP * (1 + EPS)) {
            out.add(Violation.Kind.TOTAL_NOTIONAL_ABOVE_CAP);
        }
        if (noCash || q.allocation == Allocator.Outcome.INSUFFICIENT_FUNDS) out.add(Violation.Kind.INSUFFICIENT_FUNDS);
        if (blocks.contains(Limits.Block.REWARD_RISK_LOW)) out.add(Violation.Kind.REWARD_RISK_LOW);
        if (blocks.contains(Limits.Block.REWARD_RISK_HIGH)) out.add(Violation.Kind.REWARD_RISK_HIGH);
        if (blocks.contains(Limits.Block.CHASE)) out.add(Violation.Kind.CHASE);
        return out;
    }

    /** 移動止損。往不利方向移也會照記，但標 STOP_WIDENED。 */
    public Trade moveStop(String id, BigDecimal price, long at) {
        synchronized (LOCK) {
            Book b = load();
            int i = openIndex(b, id);
            Trade t = b.trades.get(i);
            if (t.stops.isEmpty()) throw new LedgerException(Code.STOP_NOT_APPLICABLE, "long term has no stop");
            BigDecimal stop = Decimals.positive(price, "stop");
            past(at, t.stops.get(t.stops.size() - 1).at);
            if (stop.equals(t.currentStop())) throw new LedgerException(Code.STOP_UNCHANGED, "stop");
            Trade.Fields f = t.edit();
            f.stops.add(new Trade.StopMove(stop, at));
            if (t.widens(stop)) f.violations.add(new Violation(Violation.Kind.STOP_WIDENED, at));
            // 補登以前就移好的止損：先拿掉「沒有移」，StopDuty 會用新的止損重新檢查，還是不夠就再記回來
            else f.violations.removeIf(v -> v.kind == Violation.Kind.STOP_NOT_MOVED && v.at >= at);
            return replace(b, i, f);
        }
    }

    /**
     * 檢查使用者有沒有照規則移止損：在 dueAt（最晚該移好的時間）那一刻，止損應該至少到 required。
     * 沒有的話標 STOP_NOT_MOVED。同一個 dueAt 只記一次，所以 App 每次開啟都可以放心呼叫。
     *
     * @return 這次有沒有新增違規
     */
    public boolean checkStopMoved(String id, BigDecimal required, long dueAt) {
        synchronized (LOCK) {
            Book b = load();
            int i = index(b, id);
            Trade t = b.trades.get(i);
            if (t.stops.isEmpty()) throw new LedgerException(Code.STOP_NOT_APPLICABLE, "long term has no stop");
            BigDecimal need = Decimals.positive(required, "stop");
            past(dueAt, 1);
            // 還沒進場或已經出場，就沒有止損要移
            if (dueAt < t.openedAt || (!t.isOpen() && t.closedAt <= dueAt)) return false;
            BigDecimal then = t.initialStop();
            for (Trade.StopMove m : t.stops) if (m.at <= dueAt) then = m.price;
            Violation v = new Violation(Violation.Kind.STOP_NOT_MOVED, dueAt);
            if (!worse(t.direction, then, need) || t.violations.contains(v)) return false;
            Trade.Fields f = t.edit();
            f.violations.add(v);
            replace(b, i, f);
            return true;
        }
    }

    /** 全部出場。可以補登過去的時間，但不能早於進場。 */
    public Trade close(String id, BigDecimal price, long at, Trade.ExitReason reason) {
        return close(id, null, price, at, reason);
    }

    /**
     * @param part 這次賣幾顆，只有長期可以只賣一部分；null 是全部。沒賣的留在原來的編號，賣掉的另記一筆
     * @return 出場的那一筆
     */
    public Trade close(String id, BigDecimal part, BigDecimal price, long at, Trade.ExitReason reason) {
        synchronized (LOCK) {
            Book b = load();
            int i = openIndex(b, id);
            Trade t = b.trades.get(i);
            if (part != null && part.compareTo(t.qty) != 0) {
                if (t.strategy != Strategy.LONG_TERM) throw new LedgerException(Code.BAD_SIZE, "all or nothing");
                Trade sold = sell(b, i, Decimals.positive(part, "qty"), Decimals.positive(price, "exit"),
                        past(at, t.openedAt), need(reason, "reason"), null);
                save(b);
                return sold;
            }
            Trade.Fields f = t.edit();
            f.exit = Decimals.positive(price, "exit");
            f.closedAt = past(at, f.openedAt);
            f.exitReason = need(reason, "reason");
            // 補登較早的出場：那之後就沒有止損要移了
            f.violations.removeIf(v -> v.kind == Violation.Kind.STOP_NOT_MOVED && v.at >= at);
            return replace(b, i, f);
        }
    }

    /** 從第 i 筆長期賣掉一部分或全部；不存檔。 */
    private static Trade sell(Book b, int i, BigDecimal part, BigDecimal price, long at, Trade.ExitReason reason, String hedge) {
        Trade t = b.trades.get(i);
        int left = t.qty.compareTo(part);
        if (left < 0) throw new LedgerException(Code.BAD_SIZE, "more than held");
        Trade.Fields out = t.edit();
        out.exit = price;
        out.closedAt = at;
        out.exitReason = reason;
        if (hedge != null) {
            // 這筆幣本身是前一次避險賺來的：兩次都要記得，匯入時才認得出是同一批
            if (t.hedge != null && t.from == null) out.from = t.hedge;
            out.hedge = hedge;
        }
        if (left == 0) {
            Trade sold = new Trade(out);
            b.trades.set(i, sold);
            return sold;
        }
        out.id = UUID.randomUUID().toString();
        out.from = t.id; // 蓋掉上面那個沒關係：留下來的那筆還記得
        out.qty = part;
        out.violations.clear(); // 違規留在原來那筆，不要變成兩次
        Trade.Fields rest = t.edit();
        rest.qty = Decimals.positive(t.qty.subtract(part), "qty");
        b.trades.set(i, new Trade(rest));
        Trade sold = new Trade(out);
        b.trades.add(sold);
        return sold;
    }

    // ── 避險空單（docs/hedge.md） ──

    /** 全部的避險空單，照記錄的順序。 */
    public List<Hedge> hedges() {
        return Collections.unmodifiableList(load().hedges);
    }

    /** 沒有這筆就回 null。 */
    public Hedge hedge(String id) {
        Book b = load();
        int i = b.hedgeIndex(id);
        return i < 0 ? null : b.hedges.get(i);
    }

    /** 這個幣的現貨和空單合起來看。 */
    public Exposure exposure(String symbol) {
        return load().exposure(symbol(symbol));
    }

    /** 有未平倉避險空單的幣。 */
    public Map<String, Exposure> exposures() {
        Book b = load();
        Map<String, Exposure> out = new java.util.LinkedHashMap<>();
        for (Hedge h : b.hedges) if (h.isOpen() && !out.containsKey(h.symbol)) out.put(h.symbol, b.exposure(h.symbol));
        return out;
    }

    /** 這筆開下去之後，這個幣會變成怎樣；不寫入。 */
    public Exposure previewHedge(HedgeRequest q) {
        Book b = load();
        addHedge(b, q);
        return b.exposure(symbol(q.symbol));
    }

    /**
     * 記一筆避險空單。同一個幣、同一種合約已經有未平倉的，就併進去：交易所也是這樣算，
     * 分開記的話，均價、強平價、保證金和資金費都會和交易所對不起來。
     * 超過現貨也照記（已經發生的事要能記），但永久標記。
     */
    public Hedge openHedge(HedgeRequest q) {
        synchronized (LOCK) {
            Book b = load();
            Hedge h = addHedge(b, q);
            save(b);
            return h;
        }
    }

    private Hedge addHedge(Book b, HedgeRequest q) {
        Hedge.Fields f = new Hedge.Fields();
        f.symbol = symbol(q.symbol);
        if (!Market.isMajor(f.symbol)) throw new LedgerException(Code.MARKET_NOT_ALLOWED, f.symbol);
        f.kind = need(q.kind, "kind");
        int at = -1;
        for (int i = 0; i < b.hedges.size(); i++) {
            Hedge h = b.hedges.get(i);
            if (h.isOpen() && h.kind == f.kind && h.symbol.equals(f.symbol)) at = i;
        }
        f.entry = Decimals.positive(q.entry, "entry");
        f.size = Decimals.positive(q.size, "size");
        // 加開可以不加押；第一筆一定要有保證金
        f.margin = at >= 0 && q.margin == null ? BigDecimal.ZERO : Decimals.positive(q.margin, "margin");
        if (f.kind == Hedge.Kind.COIN) f.face = Hedge.face(f.symbol);
        f.costRate = Decimals.positive(BigDecimal.valueOf(Market.FUTURES.cost()), "cost");
        if (q.closeAbove != null) f.closeAbove = Decimals.positive(q.closeAbove, "closeAbove");
        f.openedAt = past(q.openedAt, 1);
        f.note = q.note == null ? "" : q.note;
        f.id = UUID.randomUUID().toString();
        checkHedge(f);
        // 之後修改時不檢查：跌下去以後，把收掉價設在進場價以下是在鎖住賺到的
        if (f.closeAbove != null && f.closeAbove.compareTo(f.entry) <= 0) throw new LedgerException(Code.CLOSE_TOO_LOW, "closeAbove");
        if (at >= 0) f = join(b.hedges.get(at), new Hedge(f));
        // 只在新開時檢查：維持保證金率是估算值，以後改了，舊的單也要讀得回來
        BigDecimal liq = new Hedge(f).liquidation();
        // 補記比最後一次加開更早的開倉時不檢查：現在這個倉位的強平價，和當時那個價格沒有關係
        Hedge before = at < 0 ? null : b.hedges.get(at);
        boolean earlier = before != null && q.openedAt < (before.addedAt == null ? before.openedAt : before.addedAt);
        if (!earlier && liq != null && liq.compareTo(q.entry) <= 0) throw new LedgerException(Code.HEDGE_MARGIN, "margin");
        if (at >= 0) b.hedges.remove(at);
        else at = b.hedges.size();
        b.hedges.add(at, new Hedge(f));
        f.beyondSpot |= b.exposure(f.symbol).uncovered().signum() > 0;
        Hedge h = new Hedge(f);
        b.hedges.set(at, h);
        return h;
    }

    /** 加開後的均價：USDT 本位照顆數平均；幣本位照張數，用「1/價格」平均。兩種都是總名目 ÷ 總顆數。 */
    private static Hedge.Fields join(Hedge old, Hedge more) {
        Hedge.Fields f = old.edit();
        if (old.face != null && old.face.compareTo(more.face) != 0) throw new LedgerException(Code.BAD_SIZE, "face changed");
        f.size = Decimals.positive(old.size.add(more.size), "size");
        f.entry = Decimals.positive(old.notional().add(more.notional()).divide(old.coins().add(more.coins()), 16,
                java.math.RoundingMode.HALF_UP), "entry");
        f.margin = Decimals.positive(old.margin.add(more.margin), "margin");
        f.openedAt = Math.min(old.openedAt, more.openedAt);
        f.addedAt = Math.max(old.addedAt == null ? old.openedAt : old.addedAt, more.openedAt);
        if (more.closeAbove != null) f.closeAbove = more.closeAbove;
        String add = "加開 " + Decimals.positive(more.size, "size").toPlainString() + (more.kind == Hedge.Kind.COIN ? " 張" : " 顆")
                + " @" + more.entry.toPlainString() + (more.note.isEmpty() ? "" : "（" + more.note + "）");
        f.note = old.note.isEmpty() ? add : old.note + "；" + add;
        return f;
    }

    /**
     * 刪掉打錯的避險單。只有還沒平的可以刪，已經平掉的部分留著。
     * 能刪是因為避險不進成績；策略的單會影響勝率和停手線，不能刪。
     */
    public void deleteHedge(String id) {
        synchronized (LOCK) {
            Book b = load();
            b.hedges.remove(openHedgeIndex(b, id));
            save(b);
        }
    }

    /** 這筆從開倉到現在的資金費，包含已經平掉的部分；和交易所紀錄的合計是同一個數字。 */
    public BigDecimal fundingTotal(String id) {
        Book b = load();
        int i = b.hedgeIndex(id);
        if (i < 0) throw new LedgerException(Code.NOT_FOUND, id);
        return b.hedges.get(i).funding.add(taken(b, id));
    }

    /** 這筆是不是已經平掉過一部分。 */
    public boolean partlyClosed(String id) {
        for (Hedge h : load().hedges) if (id.equals(h.from)) return true;
        return false;
    }

    /** 分批平掉時，已經算在那幾筆裡的資金費。 */
    private static BigDecimal taken(Book b, String id) {
        BigDecimal sum = BigDecimal.ZERO;
        for (Hedge h : b.hedges) if (id.equals(h.from)) sum = sum.add(h.funding);
        return sum;
    }

    /** 新開和讀檔共用的檢查。 */
    static void checkHedge(Hedge.Fields f) {
        if (f.kind == Hedge.Kind.COIN && f.size.stripTrailingZeros().scale() > 0) throw new LedgerException(Code.BAD_SIZE, "contracts");
    }

    /** 改一筆還沒平的避險單。每一欄都是改完之後的樣子。 */
    public static final class HedgeEdit {
        /** 進場均價、數量、總共押多少；null 是沒變。打錯了，或要和交易所顯示的一致時改。 */
        public BigDecimal entry, size, margin;
        /** null 表示不設。 */
        public BigDecimal closeAbove;
        /** 使用者看過、確認避險還在的 K 棒到哪個時間為止；0 是沒有看，之後碰過的價格照樣提醒。 */
        public long seenUntil;
        /** 從開倉到現在的合計，包含已經平掉的部分；收到是正、付出是負。 */
        public BigDecimal funding;
        public String note = "";
    }

    /** 改完之後的樣子，不寫入。 */
    public Exposure previewEdit(String id, HedgeEdit e) {
        Book b = load();
        return b.exposure(edit(b, id, e).symbol);
    }

    public Hedge editHedge(String id, HedgeEdit e) {
        synchronized (LOCK) {
            Book b = load();
            int i = openHedgeIndex(b, id);
            Hedge.Fields f = edit(b, id, e).edit();
            if (e.seenUntil > 0) f.checkedAt = Math.min(e.seenUntil, clock.now());
            Hedge h = new Hedge(f);
            b.hedges.set(i, h);
            save(b);
            return h;
        }
    }

    private static Hedge edit(Book b, String id, HedgeEdit e) {
        int i = openHedgeIndex(b, id);
        Hedge old = b.hedges.get(i);
        Hedge.Fields f = old.edit();
        if (e.entry != null) f.entry = Decimals.positive(e.entry, "entry");
        if (e.size != null) f.size = Decimals.positive(e.size, "size");
        if (e.margin != null) f.margin = Decimals.positive(e.margin, "margin");
        f.closeAbove = e.closeAbove == null ? null : Decimals.positive(e.closeAbove, "closeAbove");
        f.funding = signed((e.funding == null ? BigDecimal.ZERO : e.funding).subtract(taken(b, id)));
        f.note = e.note == null ? "" : e.note;
        checkHedge(f);
        b.hedges.set(i, new Hedge(f));
        if (f.size.compareTo(old.size) != 0) {
            // 數量是打錯的，標記也照改完的重看
            f.beyondSpot = b.exposure(f.symbol).uncovered().signum() > 0;
            b.hedges.set(i, new Hedge(f));
        }
        return b.hedges.get(i);
    }

    /** 平掉一部分或全部之後的樣子。 */
    public static final class HedgeClose {
        /** 平掉的那一筆。 */
        public final Hedge closed;
        /** 平倉前後的長期現貨顆數；USDT 本位不會變。 */
        public final BigDecimal spotBefore, spotAfter;
        /** 虧掉的幣比帳本裡的長期現貨多，扣不完的顆數；沒有是 0。 */
        public final BigDecimal missing;
        /** 平倉前這種合約的強平價（估算）；不會強平是 null。 */
        public final BigDecimal liquidation;
        /** 平倉時間比最後一次加開還早：均價已經是加開後的，算出來會和交易所不一樣。 */
        public final boolean beforeAdd;
        public final Exposure after;

        private HedgeClose(Hedge closed, BigDecimal before, BigDecimal missing, BigDecimal liquidation, Exposure after) {
            this.beforeAdd = closed.addedAt != null && closed.closedAt < closed.addedAt;
            this.liquidation = liquidation;
            this.closed = closed;
            this.spotBefore = before;
            this.spotAfter = after.spot;
            this.missing = missing;
            this.after = after;
        }
    }

    /** 不寫入，給使用者按確定之前看。 */
    public HedgeClose previewCloseHedge(String id, BigDecimal part, BigDecimal price, long at, boolean liquidated) {
        return closeHedge(load(), id, part, price, at, liquidated);
    }

    /**
     * 平倉。幣本位的賺賠是真的幣：賺的加進長期現貨，虧的從長期現貨扣掉，不然之後的顆數都會錯。
     *
     * @param part 這次平多少（和 Hedge.size 同單位），null 是全部；保證金和資金費照比例分
     * @param liquidated 被交易所強平的，賠掉整筆保證金
     */
    public HedgeClose closeHedge(String id, BigDecimal part, BigDecimal price, long at, boolean liquidated) {
        synchronized (LOCK) {
            Book b = load();
            HedgeClose c = closeHedge(b, id, part, price, at, liquidated);
            save(b);
            return c;
        }
    }

    private HedgeClose closeHedge(Book b, String id, BigDecimal part, BigDecimal price, long at, boolean liquidated) {
        int i = openHedgeIndex(b, id);
        Hedge h = b.hedges.get(i);
        BigDecimal before = b.exposure(h.symbol).spot, liquidation = b.exposure(h.symbol).liquidation(h.kind);
        Hedge.Fields f = h.edit();
        f.exit = Decimals.positive(price, "exit");
        f.closedAt = past(at, h.openedAt);
        f.liquidated = liquidated;
        BigDecimal size = part == null ? h.size : Decimals.positive(part, "size");
        int left = h.size.compareTo(size);
        if (left < 0 || h.kind == Hedge.Kind.COIN && size.scale() > 0) throw new LedgerException(Code.BAD_SIZE, "size");
        if (left > 0) {
            Hedge.Fields rest = h.edit();
            f.id = UUID.randomUUID().toString();
            f.from = h.id;
            f.size = size;
            f.margin = Decimals.positive(share(h.margin, size, h.size), "margin");
            f.funding = signed(share(h.funding, size, h.size));
            rest.size = Decimals.positive(h.size.subtract(f.size), "size");
            rest.margin = Decimals.positive(h.margin.subtract(f.margin), "margin");
            rest.funding = signed(h.funding.subtract(f.funding));
            b.hedges.set(i, new Hedge(rest));
            b.hedges.add(new Hedge(f));
        } else {
            b.hedges.set(i, new Hedge(f));
        }
        Hedge closed = new Hedge(f);
        BigDecimal missing = h.kind == Hedge.Kind.COIN ? settle(b, closed) : BigDecimal.ZERO;
        return new HedgeClose(closed, before, missing, liquidation, b.exposure(h.symbol));
    }

    private static BigDecimal share(BigDecimal all, BigDecimal part, BigDecimal of) {
        return all.multiply(part).divide(of, 12, java.math.RoundingMode.HALF_UP);
    }

    /** 把幣本位賺賠的幣記進長期現貨。以平倉價買進或賣出，合計的賺賠才不會重複算。回傳扣不完的顆數。 */
    private static BigDecimal settle(Book b, Hedge h) {
        BigDecimal coins = h.pnl().setScale(8, java.math.RoundingMode.HALF_UP);
        if (coins.signum() > 0) {
            Trade.Fields f = new Trade.Fields();
            f.id = UUID.randomUUID().toString();
            f.symbol = h.symbol;
            f.hedge = h.id;
            f.strategy = Strategy.LONG_TERM;
            f.market = Market.SPOT;
            f.direction = Direction.LONG;
            f.entry = h.exit;
            f.qty = Decimals.positive(coins, "qty");
            f.costRate = Decimals.positive(BigDecimal.valueOf(Market.SPOT.cost()), "cost");
            f.equity = Decimals.positive(coins.multiply(h.exit).setScale(8, java.math.RoundingMode.UP), "equity");
            for (Trade t : b.trades) if (t.symbol.equals(h.symbol) && t.strategy == Strategy.LONG_TERM) f.equity = t.equity;
            f.openedAt = h.closedAt;
            f.note = "幣本位避險賺到的幣";
            // 手上的都是自己長抱，賺到的幣也一樣；不然會突然叫人賣掉這一點點
            f.keep = b.keep(h.symbol);
            b.trades.add(new Trade(f));
            return BigDecimal.ZERO;
        }
        BigDecimal owed = coins.negate();
        List<Trade> lots = new ArrayList<>();
        for (Trade t : b.trades) {
            if (t.isOpen() && t.symbol.equals(h.symbol) && t.strategy == Strategy.LONG_TERM && t.openedAt <= h.closedAt) lots.add(t);
        }
        // 先扣照規則的：那些本來就要賣，先扣自己長抱的會越平越少，又要再多平避險
        lots.sort(java.util.Comparator.comparing((Trade t) -> t.own).thenComparingLong(t -> t.openedAt)); // 補記的會排在後面，不能照記錄的順序
        for (Trade t : lots) {
            if (owed.signum() == 0) break;
            BigDecimal pay = owed.min(t.qty);
            sell(b, b.indexOf(t.id), Decimals.positive(pay, "qty"), h.exit, h.closedAt, Trade.ExitReason.HEDGE_LOSS, h.id);
            owed = owed.subtract(pay);
        }
        return owed;
    }

    /** 可以是負的或 0；其他限制和一般數字一樣。 */
    static BigDecimal signed(BigDecimal v) {
        if (v == null || v.signum() == 0) return BigDecimal.ZERO;
        BigDecimal a = Decimals.positive(v.abs(), "funding");
        return v.signum() < 0 ? a.negate() : a;
    }

    private static int openHedgeIndex(Book b, String id) {
        int i = b.hedgeIndex(id);
        if (i < 0) throw new LedgerException(Code.NOT_FOUND, String.valueOf(id));
        if (!b.hedges.get(i).isOpen()) throw new LedgerException(Code.ALREADY_CLOSED, id);
        return i;
    }

    public Trade setNote(String id, String note) {
        return describe(id, note, null, false);
    }

    /**
     * 改備註；長期現貨還沒賣掉時，可以改成自己長抱或照規則。
     *
     * @param keep null 是不改
     * @param all 這個幣還沒賣掉的長期現貨全部一起改
     */
    public Trade describe(String id, String note, Keep keep, boolean all) {
        synchronized (LOCK) {
            Book b = load();
            int i = index(b, id);
            Trade.Fields f = b.trades.get(i).edit();
            f.note = note == null ? "" : note;
            b.trades.set(i, new Trade(f));
            if (keep != null) {
                openIndex(b, id);
                if (f.strategy != Strategy.LONG_TERM) throw new LedgerException(Code.MARKET_NOT_ALLOWED, "keep");
                for (int j = 0; j < b.trades.size(); j++) {
                    Trade t = b.trades.get(j);
                    if (j != i && !(all && t.isOpen() && t.strategy == Strategy.LONG_TERM && t.symbol.equals(f.symbol))) continue;
                    Trade.Fields g = t.edit();
                    g.keep = keep;
                    b.trades.set(j, new Trade(g));
                }
            }
            save(b);
            return b.trades.get(i);
        }
    }

    /**
     * 使用者確認停手，回撤和連虧從之後出場的單重新算起。只有真的停手時可以按，
     * 不然減半線就形同虛設。帳本自己絕不呼叫這個。
     */
    public HaltReset acknowledgeHalt(Strategy strategy, Collection<String> watchlist, double risk) {
        synchronized (LOCK) {
            Book b = load();
            Stats s = new Stats(need(strategy, "strategy"), b.trades, b.resets, watchlist, risk);
            if (s.level != DrawdownLines.Level.STOP) throw new LedgerException(Code.NOT_HALTED, strategy.name());
            Set<String> seen = Stats.acknowledged(b.resets);
            List<String> ids = new ArrayList<>();
            for (Trade t : b.trades) if (t.strategy == strategy && !t.isOpen() && !seen.contains(t.id)) ids.add(t.id);
            HaltReset r = new HaltReset(strategy, past(clock.now(), 1), Math.round(s.drawdown * 1e8) / 1e8, s.lossStreak, ids);
            b.resets.add(r);
            save(b);
            return r;
        }
    }

    // ── 匯出、匯入 ──

    /** @param watchlist 觀察清單自己的內容，原樣放進檔案；沒有就給 null */
    public String exportJson(String watchlist) {
        Book b = load();
        b.backups.clear();
        b.watchlist = watchlist;
        return LedgerJson.text(b, Map.of("rulesVersion", RuleConfig.VERSION, "exportedAt", clock.now()));
    }

    /** 內含 BOM，寫檔時用 UTF-8 即可。 */
    public String exportCsv() {
        return LedgerCsv.write(load().trades);
    }

    /** 只檢查、不寫入，給使用者按確定之前看。不合格的檔案一樣會丟例外。 */
    public ImportReport previewImport(String json) {
        return merge(load(), incoming(json));
    }

    /** 檔案有任何一處不合格就整份不收。照編號合併；衝突的保留手機上的並回報。 */
    public ImportReport importJson(String json) {
        Book in = incoming(json);
        synchronized (LOCK) {
            Book b = load();
            ImportReport r = merge(b, in);
            save(b);
            return r;
        }
    }

    /**
     * 別處來的檔案不能有未來的時間：那種單排序永遠在最後，也沒辦法正常出場。
     * 自己的存檔不檢查，不然手機時鐘往回調一次，整份帳本就會被當成壞掉。
     */
    private Book incoming(String json) {
        Book in = LedgerJson.read(json);
        long latest = clock.now() + IMPORT_SKEW_MS;
        for (Trade t : in.trades) {
            notAfter(t.openedAt, latest);
            for (Trade.StopMove m : t.stops) notAfter(m.at, latest);
            for (Violation v : t.violations) notAfter(v.at, latest);
            if (t.closedAt != null) notAfter(t.closedAt, latest);
        }
        for (Hedge h : in.hedges) {
            notAfter(h.openedAt, latest);
            if (h.addedAt != null) notAfter(h.addedAt, latest);
            if (h.checkedAt != null) notAfter(h.checkedAt, latest);
            if (h.closedAt != null) notAfter(h.closedAt, latest);
        }
        for (HaltReset r : in.resets) notAfter(r.at, latest);
        return in;
    }

    private static void notAfter(long at, long latest) {
        if (at > latest) throw new LedgerException(Code.BAD_TIME, "file has a future time " + at);
    }

    /**
     * 不能收的單：和手機上任何一筆是同一批的（賣掉的一部分、只平一部分、幣本位賺賠的幣），或會撞幣的，連同它們的整批。
     *
     * 分出一筆的時候，原來那筆一定跟著變。所以手機上已經有這一批的任何一筆，檔案裡多出來的就是
     * 同一件事的另一種記法（兩支手機各記一次、刪掉後又匯入舊備份），收進來同樣的幣會算兩次。
     */
    private static Set<String> clashing(Book b, Book in) {
        java.util.Map<String, List<String>> links = new java.util.HashMap<>();
        java.util.ArrayDeque<String> todo = new java.util.ArrayDeque<>();
        for (Book x : List.of(b, in)) {
            for (Trade t : x.trades) {
                link(links, t.id, t.from);
                link(links, t.id, t.hedge);
                if (x == b || b.indexOf(t.id) < 0 && b.coinTaken(t)) todo.add(t.id);
            }
            for (Hedge h : x.hedges) {
                link(links, h.id, h.from);
                if (x == b) todo.add(h.id);
            }
        }
        Set<String> out = new HashSet<>();
        while (!todo.isEmpty()) {
            String id = todo.remove();
            if (out.add(id)) todo.addAll(links.getOrDefault(id, List.of()));
        }
        return out;
    }

    private static void link(java.util.Map<String, List<String>> links, String a, String b) {
        if (b == null) return;
        links.computeIfAbsent(a, k -> new ArrayList<>()).add(b);
        links.computeIfAbsent(b, k -> new ArrayList<>()).add(a);
    }

    private static ImportReport merge(Book b, Book in) {
        int added = 0, same = 0;
        List<String> uncovered = new ArrayList<>(), doubled = new ArrayList<>();
        for (Hedge h : in.hedges) {
            if (!uncovered.contains(h.symbol) && b.exposure(h.symbol).uncovered().signum() == 0) uncovered.add(h.symbol);
            if (!doubled.contains(h.symbol) && b.exposure(h.symbol).doubled() == null) doubled.add(h.symbol);
        }
        List<ImportReport.Conflict> conflicts = new ArrayList<>();
        Set<String> clashing = clashing(b, in);
        Set<String> skipped = new HashSet<>();
        for (Trade t : in.trades) {
            int i = b.indexOf(t.id);
            if (i >= 0 && b.trades.get(i).equals(t)) {
                same++;
            } else if (i >= 0 || b.coinTaken(t)) {
                conflicts.add(new ImportReport.Conflict(t.id, t.symbol,
                        i >= 0 ? ImportReport.Why.DIFFERENT : ImportReport.Why.COIN_ALREADY_OPEN));
                skipped.add(t.id);
            } else {
                if (clashing.contains(t.id)) {
                    conflicts.add(new ImportReport.Conflict(t.id, t.symbol, ImportReport.Why.RELATED));
                    skipped.add(t.id);
                    continue;
                }
                b.trades.add(t);
                added++;
            }
        }
        for (Hedge h : in.hedges) {
            int i = b.hedgeIndex(h.id);
            if (i < 0 && clashing.contains(h.id)) {
                conflicts.add(new ImportReport.Conflict(h.id, h.symbol, ImportReport.Why.RELATED));
            } else if (i < 0) {
                b.hedges.add(h);
                added++;
            } else if (b.hedges.get(i).equals(h)) {
                same++;
            } else {
                conflicts.add(new ImportReport.Conflict(h.id, h.symbol, ImportReport.Why.DIFFERENT));
            }
        }
        uncovered.removeIf(s -> b.exposure(s).uncovered().signum() == 0);
        doubled.removeIf(s -> b.exposure(s).doubled() == null);
        for (HaltReset r : in.resets) {
            // 檔案裡的確認只能涵蓋真的從檔案來的單，不能讓手機上另一個版本的虧損跟著不算
            List<String> ids = new ArrayList<>(r.tradeIds);
            ids.removeAll(skipped);
            boolean known = ids.isEmpty();
            for (HaltReset o : b.resets) {
                known |= o.strategy == r.strategy && o.at == r.at && o.tradeIds.containsAll(ids);
            }
            if (!known) b.resets.add(new HaltReset(r.strategy, r.at, r.drawdown, r.lossStreak, ids));
        }
        return new ImportReport(added, same, conflicts, uncovered, doubled, in.watchlist);
    }

    // ── 儲存 ──

    /** 壞掉的存檔備份在哪些 key；有的話畫面一定要告訴使用者。 */
    public List<String> brokenBackups() {
        return Collections.unmodifiableList(load().backups);
    }

    /**
     * 存檔壞掉後換成了空的帳本，而使用者還沒確認過。這時「沒有持倉」不是真的，不能拿來判斷額度。
     */
    public boolean lossUnconfirmed() {
        List<String> all = brokenBackups();
        return !all.isEmpty() && !all.get(all.size() - 1).equals(kv.get(ACK_KEY));
    }

    /** 使用者看過了，接受用目前的帳本繼續。備份不會刪；之後又壞一次會再問。 */
    public void confirmLoss() {
        List<String> all = brokenBackups();
        if (!all.isEmpty()) kv.put(ACK_KEY, all.get(all.size() - 1));
    }

    /** 壞掉的原文，讓使用者可以複製出去。 */
    public String brokenText(String key) {
        return key.startsWith(BACKUP_KEY) ? kv.get(key) : null;
    }

    /**
     * 存檔壞掉時：先把原文放到備份 key，成功之後才換成空的帳本，並記下備份在哪。
     * 存檔比 App 新時直接丟 NEWER_VERSION：當成空的會讓風險額度算錯，更新 App 就好了。
     */
    private Book load() {
        synchronized (LOCK) {
            String text = kv.get(KEY);
            if (text == null) return new Book();
            try {
                return LedgerJson.read(text);
            } catch (LedgerException e) {
                if (e.code == Code.NEWER_VERSION) throw e;
                Book b = new Book();
                // 之前也壞過的話，舊備份都不能蓋掉
                String key = BACKUP_KEY;
                for (int n = 2; kv.get(key) != null; n++) {
                    b.backups.add(key);
                    key = BACKUP_KEY + "." + n;
                }
                kv.put(key, text);
                b.backups.add(key);
                save(b);
                return b;
            }
        }
    }

    private void save(Book b) {
        String text = LedgerJson.text(b, Map.of());
        // 先確定讀得回來才寫：寫進一份讀不懂的帳本，下次開啟就會被當成壞掉
        LedgerJson.read(text);
        kv.put(KEY, text);
    }

    // ── 小工具 ──

    private Trade replace(Book b, int i, Trade.Fields f) {
        Trade t = new Trade(f);
        b.trades.set(i, t);
        save(b);
        return t;
    }

    private static int index(Book b, String id) {
        int i = b.indexOf(id);
        if (i < 0) throw new LedgerException(Code.NOT_FOUND, String.valueOf(id));
        return i;
    }

    private static int openIndex(Book b, String id) {
        int i = index(b, id);
        if (!b.trades.get(i).isOpen()) throw new LedgerException(Code.ALREADY_CLOSED, id);
        return i;
    }

    private long past(long at, long notBefore) {
        if (at < notBefore || at > clock.now() || at > MAX_TIME) throw new LedgerException(Code.BAD_TIME, String.valueOf(at));
        return at;
    }

    private static <T> T need(T v, String name) {
        if (v == null) throw new LedgerException(Code.MISSING_FIELD, name);
        return v;
    }

    /** 代號統一大寫，不然 btcusdt 和 BTCUSDT 會被當成兩個幣。 */
    static String symbol(String s) {
        String v = s == null ? "" : s.trim().toUpperCase(Locale.ROOT);
        if (v.isEmpty()) throw new LedgerException(Code.MISSING_FIELD, "symbol");
        return v;
    }

    static boolean wrongSide(Direction dir, BigDecimal entry, BigDecimal stop) {
        return dir == Direction.LONG ? stop.compareTo(entry) >= 0 : stop.compareTo(entry) <= 0;
    }

    /** a 比 b 不利：做多時比較低，做空時比較高。 */
    static boolean worse(Direction dir, BigDecimal a, BigDecimal b) {
        return dir == Direction.LONG ? a.compareTo(b) < 0 : a.compareTo(b) > 0;
    }
}
