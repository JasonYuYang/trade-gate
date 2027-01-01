package tw.tradegate.core.ledger;

import tw.tradegate.core.Keep;
import tw.tradegate.core.Settings;
import tw.tradegate.core.board.Board;
import tw.tradegate.core.board.Plan;
import tw.tradegate.core.data.Candle;
import tw.tradegate.core.data.CoinData;
import tw.tradegate.rules.Allocator;
import tw.tradegate.rules.CoinCheck;
import tw.tradegate.rules.Direction;
import tw.tradegate.rules.Filters;
import tw.tradegate.rules.Gate;
import tw.tradegate.rules.Limits;
import tw.tradegate.rules.Market;
import tw.tradegate.rules.RuleConfig;
import tw.tradegate.rules.Sizing;
import tw.tradegate.rules.Strategy;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 「記一筆」表單的內容。欄位都是使用者打的原文，所以旋轉畫面、打到一半都不會變。
 *
 * 從今天的訊號帶入時，記住當時守門和分配額度的結果；自己填的沒有訊號，一律當成「不開」。
 */
public final class TradeForm {
    public enum Field { SYMBOL, DIRECTION, ENTRY, QTY, STOP, EQUITY, RISK, REWARD_RISK, TIME }

    /** 檢查結果：有 errors 就沒有 request。 */
    public static final class Checked {
        public final OpenRequest request;
        public final Map<Field, String> errors;

        Checked(OpenRequest request, Map<Field, String> errors) {
            this.request = request;
            this.errors = errors;
        }
    }

    /** 每張表單一個，避免同一張存兩次。 */
    public String token = UUID.randomUUID().toString();
    public String symbol = "", entry = "", qty = "", stop = "", equity = "", risk = "", rewardRisk = "", note = "";
    public Strategy strategy = Strategy.MID;
    public Direction direction = Direction.LONG;
    /** 長期：照規則，還是自己長抱。null 是還沒選，跟著這個幣手上的走。 */
    public Keep keep;
    /** 進場時間；null 是「現在」，存檔那一刻才決定。 */
    public Long at;

    /** 從今天的訊號帶入的；以下只有這時有意義。 */
    public boolean planned;
    /** 訊號那根 K 棒的收盤時間。 */
    public long signalAt;
    public String signalClose = "";
    public Gate.Decision gate;
    public Allocator.Outcome allocation;

    /** 自己填：只帶入設定頁的三個數字。 */
    public static TradeForm manual(Settings s) {
        TradeForm f = new TradeForm();
        if (s.equity() != null) f.equity = Amounts.plain(s.equity());
        f.risk = Amounts.plain(BigDecimal.valueOf(s.risk()).movePointRight(2));
        f.rewardRisk = Amounts.plain(s.rewardRisk());
        return f;
    }

    /** 帶入這個幣今天的計畫；今天沒有訊號就只帶入幣和策略。 */
    public static TradeForm from(Board.Row r, Strategy st, Settings s) {
        TradeForm f = manual(s);
        f.symbol = r.symbol();
        f.strategy = st;
        if (st == Strategy.LONG_TERM) {
            f.fillLongTerm(r, s);
            return f;
        }
        Plan p = plan(r, st);
        if (p.signal.kind != CoinCheck.Kind.SIGNAL) return f;
        boolean mid = st == Strategy.MID;
        List<Candle> h4 = r.coin.h4.value;
        f.planned = true;
        f.direction = p.signal.direction;
        f.signalAt = mid ? r.check.dailyCloseAt : h4.get(h4.size() - 1).bar.openTime + RuleConfig.H4_MS;
        f.signalClose = Amounts.plain(mid ? r.check.midReading.close : r.check.shortReading.close);
        f.gate = p.signal.gate.decision;
        f.stop = Amounts.stop(p.signal.stop, f.direction == Direction.LONG);
        if (p.price != null) f.entry = Amounts.plain(p.price);
        if (p.slot != null) {
            f.allocation = p.slot.outcome;
            if (p.slot.size != null && !p.slot.size.tooSmall) f.qty = Amounts.plain(p.slot.size.qty);
        }
        return f;
    }

    public static Plan plan(Board.Row r, Strategy st) {
        return st == Strategy.SHORT ? r.shortTerm : r.mid;
    }

    /** 長期：帶入現價，還沒到目標占比時帶入差多少。 */
    private void fillLongTerm(Board.Row r, Settings s) {
        Double price = r.coin.price.value;
        if (price == null) return;
        entry = Amounts.plain(price);
        Filters f = r.coin.filters.value;
        if (r.offRule()) return; // 不照規則，就不幫他算要補多少
        if (f == null || r.longShare == null || r.check.longTerm.target <= r.longShare) return;
        BigDecimal q = BigDecimal.valueOf((r.check.longTerm.target - r.longShare) * s.equity() / price)
                .divide(f.stepSize, 0, RoundingMode.DOWN).multiply(f.stepSize);
        if (q.compareTo(f.minQty) >= 0 && q.multiply(BigDecimal.valueOf(price)).compareTo(f.minNotional) >= 0) {
            qty = Amounts.plain(q);
        }
    }

    /** 沒選時：手上全部都是「都不提醒」才跟著，其他一律照規則；猜錯了會看到提醒，不會該賣卻沒說。 */
    public Keep keep(Board.Row r) {
        if (!longTerm()) return Keep.RULE;
        return keep != null ? keep : r != null && r.offRule() ? Keep.OWN : Keep.RULE;
    }

    public boolean longTerm() {
        return strategy == Strategy.LONG_TERM;
    }

    /** null 表示這個組合不做。 */
    public Market market() {
        return Market.of(strategy, symbol, direction);
    }

    /** 進場時間在訊號那根收盤之後、下一根收盤之前，訊號才算數。 */
    public boolean signalCovers(long when) {
        long step = strategy == Strategy.SHORT ? RuleConfig.H4_MS : RuleConfig.DAY_MS;
        return planned && when >= signalAt && when < signalAt + step;
    }

    /** 這個時間進場，守門的結果是什麼。長期不看。 */
    public Gate.Decision gateAt(long when) {
        return signalCovers(when) ? gate : Gate.Decision.NO_OPEN;
    }

    /** 這個幣今天的下單限制；沒有是 null。 */
    public Filters filters(CoinData c) {
        Market m = c == null ? null : market();
        return m == null ? null : m == Market.SPOT ? c.filters.value : c.futuresFilters.value;
    }

    /** 照表單現在的數字算倉位；數字不齊或不合理是 null。 */
    public Sizing.Result size(Filters f, Allocator.Account acc, long when) {
        if (f == null || longTerm() || market() == null) return null;
        try {
            BigDecimal e = Amounts.parse(entry), s = Amounts.parse(stop), q = Amounts.parse(equity), r = Amounts.parse(risk);
            if (e == null || s == null || q == null || r == null) return null;
            Sizing.Input in = new Sizing.Input();
            in.market = market();
            in.direction = direction;
            in.equity = q.doubleValue();
            in.risk = Limits.effectiveRisk(r.movePointLeft(2).doubleValue(), gateAt(when) == Gate.Decision.HALF);
            in.entry = e.doubleValue();
            in.stop = s.doubleValue();
            in.cashUsed = acc.cashUsed;
            in.futuresNotionalUsed = acc.futuresNotionalUsed;
            in.filters = f;
            // 少打或多打幾個零時，找「需要多少本金」會跑非常久
            double steps = f.minNotional.doubleValue() / Math.min(in.entry, in.stop) / f.stepSize.doubleValue();
            if (steps > 1e8 || in.risk < 1e-5 || in.risk > 1 || in.entry > 100 * in.stop || in.stop > 100 * in.entry) return null;
            return Sizing.size(in);
        } catch (IllegalArgumentException e) { // 含 NumberFormatException
            return null;
        }
    }

    /**
     * @param known 觀察清單。只收清單裡的幣：不在清單上就不會下載資料，也不會提醒移止損
     */
    public Checked check(long now, java.util.Collection<String> known, Filters f, Allocator.Account acc) {
        Map<Field, String> bad = new EnumMap<>(Field.class);
        OpenRequest q = new OpenRequest();
        q.symbol = symbol;
        q.strategy = strategy;
        q.direction = direction;
        q.note = note.trim();
        q.keep = longTerm() && keep != null ? keep : Keep.RULE;
        q.openedAt = at == null ? now : at;
        if (symbol.isEmpty()) bad.put(Field.SYMBOL, "請選一個幣");
        else if (!known.contains(symbol)) bad.put(Field.SYMBOL, "這個幣不在觀察清單，請先加回清單");
        else if (market() == null) bad.put(Field.DIRECTION, LedgerWords.error(LedgerException.Code.MARKET_NOT_ALLOWED));
        if (q.openedAt > now) bad.put(Field.TIME, "時間不能在未來");
        q.entry = number(entry, Field.ENTRY, bad);
        q.qty = number(qty, Field.QTY, bad);
        q.equity = number(equity, Field.EQUITY, bad);
        if (!longTerm()) {
            q.stop = number(stop, Field.STOP, bad);
            if (q.stop != null && q.entry != null && Ledger.wrongSide(direction, q.entry, q.stop)) {
                bad.put(Field.STOP, LedgerWords.stopSide(direction));
            }
            BigDecimal r = number(risk, Field.RISK, bad);
            if (r != null && r.compareTo(BigDecimal.valueOf(100)) > 0) bad.put(Field.RISK, "風險不能超過 100%");
            if (r != null) q.risk = r.movePointLeft(2).doubleValue();
            BigDecimal rr = number(rewardRisk, Field.REWARD_RISK, bad);
            if (rr != null) q.rewardRisk = rr.doubleValue();
        }
        if (!bad.isEmpty()) return new Checked(null, bad);
        if (!longTerm()) {
            q.gate = gateAt(q.openedAt);
            if (signalCovers(q.openedAt)) {
                q.allocation = allocation;
                q.signalClose = new BigDecimal(signalClose);
            }
            Sizing.Result size = size(f, acc, q.openedAt);
            if (size != null && size.tooSmall) q.allocation = Allocator.Outcome.INSUFFICIENT_FUNDS;
            else if (size != null) q.computedQty = size.qty;
        }
        return new Checked(q, bad);
    }

    /** 讀一格；有問題就記到 bad 並回 null。 */
    static BigDecimal number(String text, Field field, Map<Field, String> bad) {
        String problem = LedgerWords.numberProblem(text);
        if (problem == null) return Amounts.parse(text);
        bad.put(field, problem);
        return null;
    }

    // ---- 旋轉畫面時保存 ----

    public HashMap<String, String> save() {
        HashMap<String, String> m = new HashMap<>();
        m.put("token", token);
        m.put("symbol", symbol);
        m.put("entry", entry);
        m.put("qty", qty);
        m.put("stop", stop);
        m.put("equity", equity);
        m.put("risk", risk);
        m.put("rr", rewardRisk);
        m.put("note", note);
        m.put("strategy", strategy.name());
        m.put("direction", direction.name());
        if (at != null) m.put("at", at.toString());
        if (keep != null) m.put("keep", keep.name());
        if (planned) {
            m.put("signalAt", String.valueOf(signalAt));
            m.put("signalClose", signalClose);
            m.put("gate", gate.name());
            if (allocation != null) m.put("allocation", allocation.name());
        }
        return m;
    }

    public static TradeForm restore(Map<String, String> m) {
        TradeForm f = new TradeForm();
        f.token = m.get("token");
        f.symbol = m.get("symbol");
        f.entry = m.get("entry");
        f.qty = m.get("qty");
        f.stop = m.get("stop");
        f.equity = m.get("equity");
        f.risk = m.get("risk");
        f.rewardRisk = m.get("rr");
        f.note = m.get("note");
        f.strategy = Strategy.valueOf(m.get("strategy"));
        f.direction = Direction.valueOf(m.get("direction"));
        f.at = m.containsKey("at") ? Long.valueOf(m.get("at")) : null;
        f.keep = m.containsKey("keep") ? Keep.valueOf(m.get("keep")) : null;
        f.planned = m.containsKey("signalAt");
        if (f.planned) {
            f.signalAt = Long.parseLong(m.get("signalAt"));
            f.signalClose = m.get("signalClose");
            f.gate = Gate.Decision.valueOf(m.get("gate"));
            f.allocation = m.containsKey("allocation") ? Allocator.Outcome.valueOf(m.get("allocation")) : null;
        }
        return f;
    }
}
