package tw.tradegate.core.ledger;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import tw.tradegate.core.ledger.LedgerException.Code;
import tw.tradegate.rules.Direction;
import tw.tradegate.rules.Market;
import tw.tradegate.rules.Strategy;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * 帳本和 JSON 互轉。讀的時候每一欄都檢查，有一欄不對就整份不收。
 *
 * 不檢查「這個幣能不能做空」這類會隨設定改變的規則：以後改了設定，舊帳本也要讀得回來。
 * 只用手機上的 org.json 也有的方法；getString 之類會偷偷轉型，所以自己檢查型別。
 */
final class LedgerJson {
    /** 版本 2 多了避險空單和「自己長抱」，也允許長期現貨和空單並存。用不到就還是寫 1，舊的 App 才讀得懂。 */
    static final int VERSION = 2;
    static final String FORMAT = "trade-gate-ledger";

    private LedgerJson() {}

    /** 存檔和匯出的文字。寫不出來就丟例外，不會給一份缺東西的。 */
    static String text(Book b, Map<String, Object> extra) {
        try {
            JSONObject o = write(b);
            for (Map.Entry<String, Object> e : extra.entrySet()) o.put(e.getKey(), e.getValue());
            String text = o.toString();
            if (text == null) throw new JSONException("cannot serialize"); // 手機上的 toString 失敗時是回 null
            return text;
        } catch (JSONException e) {
            throw new IllegalStateException("ledger cannot be written", e);
        }
    }

    private static JSONObject write(Book b) throws JSONException {
        JSONArray trades = new JSONArray(), resets = new JSONArray(), backups = new JSONArray();
        for (Trade t : b.trades) trades.put(trade(t));
        for (HaltReset r : b.resets) {
            JSONArray ids = new JSONArray();
            for (String id : r.tradeIds) ids.put(id);
            resets.put(new JSONObject().put("strategy", r.strategy.name()).put("at", r.at)
                    .put("drawdown", plain(r.drawdown)).put("lossStreak", r.lossStreak).put("trades", ids));
        }
        for (String k : b.backups) backups.put(k);
        JSONObject o = new JSONObject().put("format", FORMAT).put("version", b.needsVersion2() ? 2 : 1)
                .put("trades", trades).put("resets", resets);
        if (!b.hedges.isEmpty()) {
            JSONArray hedges = new JSONArray();
            for (Hedge h : b.hedges) hedges.put(hedge(h));
            o.put("hedges", hedges);
        }
        if (backups.length() > 0) o.put("backups", backups);
        if (b.watchlist != null) o.put("watchlist", b.watchlist);
        return o;
    }

    private static JSONObject trade(Trade t) throws JSONException {
        JSONArray stops = new JSONArray(), marks = new JSONArray();
        for (Trade.StopMove m : t.stops) stops.put(new JSONObject().put("price", m.price.toPlainString()).put("at", m.at));
        for (Violation v : t.violations) marks.put(new JSONObject().put("kind", v.kind.name()).put("at", v.at));
        JSONObject o = new JSONObject().put("id", t.id).put("symbol", t.symbol).put("strategy", t.strategy.name())
                .put("market", t.market.name()).put("direction", t.direction.name())
                .put("entry", t.entry.toPlainString()).put("qty", t.qty.toPlainString()).put("openedAt", t.openedAt)
                .put("costRate", t.costRate.toPlainString()).put("equity", t.equity.toPlainString())
                .put("stops", stops).put("violations", marks).put("note", t.note);
        if (!t.stops.isEmpty()) o.put("risk", plain(t.risk)).put("rewardRisk", plain(t.rewardRisk));
        if (t.from != null) o.put("from", t.from);
        if (t.hedge != null) o.put("hedge", t.hedge);
        if (t.own) o.put("keep", t.keep.name());
        if (!t.isOpen()) {
            o.put("exit", t.exit.toPlainString()).put("closedAt", t.closedAt.longValue())
                    .put("exitReason", t.exitReason.name());
        }
        return o;
    }

    private static JSONObject hedge(Hedge h) throws JSONException {
        JSONObject o = new JSONObject().put("id", h.id).put("symbol", h.symbol).put("kind", h.kind.name())
                .put("entry", h.entry.toPlainString()).put("size", h.size.toPlainString())
                .put("margin", h.margin.toPlainString()).put("costRate", h.costRate.toPlainString())
                .put("openedAt", h.openedAt).put("beyondSpot", h.beyondSpot).put("note", h.note);
        if (h.addedAt != null) o.put("addedAt", h.addedAt.longValue());
        if (h.checkedAt != null) o.put("checkedAt", h.checkedAt.longValue());
        if (h.from != null) o.put("from", h.from);
        if (h.face != null) o.put("face", h.face.toPlainString());
        if (h.closeAbove != null) o.put("closeAbove", h.closeAbove.toPlainString());
        if (h.funding.signum() > 0) o.put("fundingReceived", h.funding.toPlainString());
        if (h.funding.signum() < 0) o.put("fundingPaid", h.funding.negate().toPlainString());
        if (!h.isOpen()) {
            o.put("exit", h.exit.toPlainString()).put("closedAt", h.closedAt.longValue()).put("liquidated", h.liquidated);
        }
        return o;
    }

    private static Hedge readHedge(JSONObject o) {
        Hedge.Fields f = new Hedge.Fields();
        f.id = text(o, "id");
        f.symbol = text(o, "symbol");
        if (f.id.trim().isEmpty() || !f.symbol.equals(Ledger.symbol(f.symbol))) throw bad("id or symbol");
        if (o.has("from")) f.from = text(o, "from");
        f.kind = pick(Hedge.Kind.class, o, "kind");
        f.entry = decimal(o, "entry");
        f.size = decimal(o, "size");
        f.margin = decimal(o, "margin");
        f.costRate = decimal(o, "costRate");
        if (f.costRate.compareTo(BigDecimal.ONE) >= 0) throw bad("costRate");
        f.openedAt = time(o, "openedAt");
        if (o.has("addedAt")) f.addedAt = time(o, "addedAt");
        if (o.has("checkedAt")) f.checkedAt = time(o, "checkedAt");
        f.beyondSpot = flag(o, "beyondSpot");
        f.note = text(o, "note");
        if (o.has("face") != (f.kind == Hedge.Kind.COIN)) throw bad("face");
        if (o.has("face")) f.face = decimal(o, "face");
        if (o.has("closeAbove")) f.closeAbove = decimal(o, "closeAbove");
        if (o.has("fundingReceived") && o.has("fundingPaid")) throw bad("funding");
        if (o.has("fundingReceived")) f.funding = decimal(o, "fundingReceived");
        if (o.has("fundingPaid")) f.funding = decimal(o, "fundingPaid").negate();
        boolean closed = o.has("exit");
        if (closed != o.has("closedAt") || closed != o.has("liquidated")) throw bad("half closed");
        if (closed) {
            f.exit = decimal(o, "exit");
            f.closedAt = time(o, "closedAt");
            f.liquidated = flag(o, "liquidated");
            if (f.closedAt < f.openedAt) throw bad("closed before open");
        }
        Ledger.checkHedge(f);
        return new Hedge(f);
    }

    private static boolean flag(JSONObject o, String name) {
        Object v = o.opt(name);
        if (!(v instanceof Boolean)) throw bad(name);
        return (Boolean) v;
    }

    private static String plain(double v) {
        return BigDecimal.valueOf(v).toPlainString();
    }

    /** 不合格就丟 BAD_FILE 或 NEWER_VERSION，不會回傳一半的內容。 */
    static Book read(String text) {
        if (text == null) throw bad("empty");
        try {
            JSONObject o = new JSONObject(text.startsWith("\uFEFF") ? text.substring(1) : text);
            if (!FORMAT.equals(o.opt("format"))) throw bad("format");
            // 先看版本：新版的內容這裡看不懂，不能說它壞掉
            long version = whole(o, "version");
            if (version > VERSION) throw new LedgerException(Code.NEWER_VERSION, "version " + version);
            if (version < 1) throw bad("version");
            return book(o);
        } catch (JSONException e) {
            throw bad(e.getMessage());
        } catch (StackOverflowError e) {
            throw bad("nested too deep"); // 惡意或拿錯的檔案，不能讓 App 閃退
        } catch (LedgerException e) {
            throw e.code == Code.BAD_FILE || e.code == Code.NEWER_VERSION ? e : bad(e.getMessage());
        }
    }

    private static Book book(JSONObject o) {
        Book b = new Book();
        JSONArray a = array(o, "trades");
        for (int i = 0; i < a.length(); i++) {
            Trade t = readTrade(object(a, i));
            if (b.indexOf(t.id) >= 0) throw bad("duplicate id " + t.id);
            if (b.coinTaken(t)) throw bad("two open trades on " + t.symbol);
            b.trades.add(t);
        }
        if (o.has("hedges")) {
            a = array(o, "hedges");
            for (int i = 0; i < a.length(); i++) {
                Hedge h = readHedge(object(a, i));
                if (b.hedgeIndex(h.id) >= 0) throw bad("duplicate id " + h.id);
                b.hedges.add(h); // 超過現貨不拒收：現貨先賣掉的狀態也要讀得回來
            }
        }
        a = array(o, "resets");
        for (int i = 0; i < a.length(); i++) b.resets.add(readReset(object(a, i), b));
        if (o.has("backups")) {
            a = array(o, "backups");
            for (int i = 0; i < a.length(); i++) b.backups.add(string(a.opt(i), "backups"));
        }
        if (o.has("watchlist")) b.watchlist = text(o, "watchlist");
        return b;
    }

    private static HaltReset readReset(JSONObject o, Book b) {
        Strategy s = pick(Strategy.class, o, "strategy");
        JSONArray a = array(o, "trades");
        Set<String> ids = new LinkedHashSet<>();
        for (int i = 0; i < a.length(); i++) {
            String id = string(a.opt(i), "reset trade");
            int at = b.indexOf(id);
            if (at < 0 || b.trades.get(at).isOpen() || b.trades.get(at).strategy != s || !ids.add(id)) {
                throw bad("reset trade " + id);
            }
        }
        String dd = text(o, "drawdown");
        double drawdown = isZero(dd) ? 0 : Decimals.parse(dd, "drawdown").doubleValue();
        long streak = whole(o, "lossStreak");
        // 連虧可以比涵蓋的單多：匯入時有衝突的單會從涵蓋名單拿掉
        if (ids.isEmpty() || drawdown > 1 || streak < 0 || streak > Integer.MAX_VALUE) throw bad("reset");
        return new HaltReset(s, time(o, "at"), drawdown, (int) streak, new ArrayList<>(ids));
    }

    private static boolean isZero(String s) {
        return s.equals("0") || s.equals("0.0");
    }

    private static Trade readTrade(JSONObject o) {
        Trade.Fields f = new Trade.Fields();
        f.id = text(o, "id");
        f.symbol = text(o, "symbol");
        if (f.id.trim().isEmpty() || !f.symbol.equals(Ledger.symbol(f.symbol))) throw bad("id or symbol");
        if (o.has("from")) f.from = text(o, "from");
        if (o.has("hedge")) f.hedge = text(o, "hedge");
        f.strategy = pick(Strategy.class, o, "strategy");
        f.market = pick(Market.class, o, "market");
        f.direction = pick(Direction.class, o, "direction");
        f.entry = decimal(o, "entry");
        f.qty = decimal(o, "qty");
        f.openedAt = time(o, "openedAt");
        f.costRate = decimal(o, "costRate");
        if (f.costRate.compareTo(BigDecimal.ONE) >= 0) throw bad("costRate");
        f.equity = decimal(o, "equity");
        f.note = text(o, "note");
        JSONArray a = array(o, "stops");
        long last = f.openedAt;
        for (int i = 0; i < a.length(); i++) {
            JSONObject m = object(a, i);
            long at = time(m, "at");
            if (at < last || (i == 0 && at != f.openedAt)) throw bad("stop time");
            last = at;
            f.stops.add(new Trade.StopMove(decimal(m, "price"), at));
        }
        a = array(o, "violations");
        for (int i = 0; i < a.length(); i++) {
            JSONObject v = object(a, i);
            f.violations.add(new Violation(pick(Violation.Kind.class, v, "kind"), time(v, "at")));
        }
        boolean longTerm = f.strategy == Strategy.LONG_TERM;
        if (longTerm != f.stops.isEmpty()) throw bad("stops");
        if (o.has("keep")) f.keep = pick(tw.tradegate.core.Keep.class, o, "keep");
        if (f.keep.own() && !longTerm) throw bad("keep");
        if (longTerm && f.market != Market.SPOT) throw bad("long term is spot");
        if (f.market == Market.SPOT && f.direction != Direction.LONG) throw bad("spot is long only");
        if (!longTerm) {
            if (Ledger.wrongSide(f.direction, f.entry, f.stops.get(0).price)) throw bad("stop side");
            f.risk = Decimals.positive(decimal(o, "risk").doubleValue(), "risk");
            if (f.risk > 1) throw bad("risk");
            f.rewardRisk = Decimals.positive(decimal(o, "rewardRisk").doubleValue(), "rewardRisk");
        }
        boolean closed = o.has("exit");
        if (closed != o.has("closedAt") || closed != o.has("exitReason")) throw bad("half closed");
        if (closed) {
            f.exit = decimal(o, "exit");
            f.closedAt = time(o, "closedAt");
            if (f.closedAt < f.openedAt) throw bad("closed before open");
            f.exitReason = pick(Trade.ExitReason.class, o, "exitReason");
        }
        return new Trade(f);
    }

    static LedgerException bad(String detail) {
        return new LedgerException(Code.BAD_FILE, detail);
    }

    private static String string(Object v, String name) {
        if (!(v instanceof String)) throw bad(name);
        return (String) v;
    }

    private static String text(JSONObject o, String name) {
        return string(o.opt(name), name);
    }

    private static BigDecimal decimal(JSONObject o, String name) {
        return Decimals.parse(text(o, name), name);
    }

    private static long whole(JSONObject o, String name) {
        Object v = o.opt(name);
        if (!(v instanceof Integer || v instanceof Long)) throw bad(name);
        return ((Number) v).longValue();
    }

    private static long time(JSONObject o, String name) {
        long v = whole(o, name);
        if (v <= 0 || v > Ledger.MAX_TIME) throw bad(name);
        return v;
    }

    private static <E extends Enum<E>> E pick(Class<E> type, JSONObject o, String name) {
        try {
            return Enum.valueOf(type, text(o, name));
        } catch (IllegalArgumentException e) {
            throw bad(name);
        }
    }

    private static JSONArray array(JSONObject o, String name) {
        Object v = o.opt(name);
        if (!(v instanceof JSONArray)) throw bad(name);
        return (JSONArray) v;
    }

    private static JSONObject object(JSONArray a, int i) {
        Object v = a.opt(i);
        if (!(v instanceof JSONObject)) throw bad("item " + i);
        return (JSONObject) v;
    }
}
