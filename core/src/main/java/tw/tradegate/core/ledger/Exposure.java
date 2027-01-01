package tw.tradegate.core.ledger;

import tw.tradegate.rules.Direction;
import tw.tradegate.rules.Strategy;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;

/**
 * 一個幣現在的現貨和空單合起來看。
 *
 * 能拿來抵的只有長期現貨：中期現貨碰到止損就會賣掉。押在幣本位的幣本來就是長期現貨的一部分，不另外加。
 */
public final class Exposure {
    /** 買進時會扣手續費，現貨常常比整數少一點；差這麼少不算沒有現貨。 */
    private static final BigDecimal TOLERANCE = new BigDecimal("0.005");

    public final String symbol;
    /** 長期現貨、中期現貨、照訊號開的空單，各幾顆。 */
    public final BigDecimal spot, midSpot, signalShort;
    /** 未平倉的避險空單合計幾顆、押了幾顆幣。 */
    public final BigDecimal hedged, pledged;
    public final List<Hedge> hedges;
    private final List<Trade> longTerm;
    /** 已經賣掉（或付掉）的長期、已經平掉的避險，換成 USDT 的賺賠；一筆都沒有是 null。 */
    public final BigDecimal soldPnl, pastPnl;
    private final List<Trade> shorts = new ArrayList<>();

    Exposure(String symbol, Collection<Trade> trades, Collection<Hedge> all) {
        this.symbol = symbol;
        BigDecimal s = BigDecimal.ZERO, m = s, n = s, h = s, p = s;
        List<Trade> lots = new ArrayList<>();
        BigDecimal sold = null, past = null;
        for (Trade t : trades) {
            if (!t.isOpen() && t.symbol.equals(symbol) && t.strategy == Strategy.LONG_TERM) {
                sold = (sold == null ? BigDecimal.ZERO : sold).add(t.pnl());
            }
            if (!t.isOpen() || !t.symbol.equals(symbol)) continue;
            if (t.strategy == Strategy.LONG_TERM) {
                s = s.add(t.qty);
                lots.add(t);
            } else if (t.direction == Direction.LONG) {
                m = m.add(t.qty);
            } else {
                n = n.add(t.qty);
                shorts.add(t);
            }
        }
        List<Hedge> open = new ArrayList<>();
        for (Hedge x : all) {
            if (!x.isOpen() && x.symbol.equals(symbol)) {
                past = (past == null ? BigDecimal.ZERO : past).add(x.usdt(x.pnl(), x.exit));
            }
            if (!x.isOpen() || !x.symbol.equals(symbol)) continue;
            open.add(x);
            h = h.add(x.coins());
            if (x.kind == Hedge.Kind.COIN) p = p.add(x.margin);
        }
        soldPnl = sold;
        pastPnl = past;
        spot = s;
        midSpot = m;
        signalShort = n;
        hedged = h;
        pledged = p;
        longTerm = Collections.unmodifiableList(lots);
        hedges = Collections.unmodifiableList(open);
    }

    /** 有幾顆避險空單沒有現貨可以抵；沒有是 0。 */
    public BigDecimal uncovered() {
        return over(hedged, spot);
    }

    /** 賣現貨之前要先平多少避險。幣本位用張數：平倉頁填的就是張數，而且要用進場均價換算，用現價換會平不夠。 */
    public static final class Close {
        /** USDT 本位幾顆、幣本位幾張、那幾張約幾顆。 */
        public final BigDecimal usdt, contracts, contractCoins;
        /** 每一種都要全部平掉。 */
        public final boolean all;

        private Close(BigDecimal usdt, BigDecimal contracts, BigDecimal contractCoins, boolean all) {
            this.usdt = usdt;
            this.contracts = contracts;
            this.contractCoins = contractCoins;
            this.all = all;
        }
    }

    /**
     * 現貨只剩 left 顆之前，要先平掉多少避險；不用是 null。
     * 先看幣本位押的幣夠不夠（平幾成，就拿回幾成，平 USDT 本位沒有用）；再看空單抵不抵得完，還多的先平 USDT 本位。
     */
    public Close closeFirst(BigDecimal left) {
        BigDecimal usdt = BigDecimal.ZERO, contracts = usdt, coins = usdt, u = usdt, n = usdt;
        for (Hedge h : of(Hedge.Kind.USDT)) usdt = usdt.add(h.coins());
        for (Hedge h : of(Hedge.Kind.COIN)) {
            contracts = contracts.add(h.size);
            coins = coins.add(h.coins());
        }
        BigDecimal stuck = over(pledged, left);
        if (stuck.signum() > 0) n = part(contracts, stuck, pledged);
        BigDecimal rest = over(hedged.subtract(coins(n, coins, contracts)), left);
        if (rest.signum() > 0) {
            u = rest.min(usdt);
            rest = rest.subtract(u);
            if (rest.signum() > 0 && contracts.signum() > 0) n = n.add(part(contracts, rest, coins)).min(contracts);
        }
        if (u.signum() == 0 && n.signum() == 0) return null;
        return new Close(u, n, coins(n, coins, contracts), u.compareTo(usdt) == 0 && n.compareTo(contracts) == 0);
    }

    /** size 的 a/b，進位到整張，不超過 size。 */
    private static BigDecimal part(BigDecimal size, BigDecimal a, BigDecimal b) {
        return size.multiply(a).divide(b, 6, java.math.RoundingMode.HALF_UP).setScale(0, java.math.RoundingMode.UP).min(size);
    }

    private static BigDecimal coins(BigDecimal n, BigDecimal coins, BigDecimal contracts) {
        return n.signum() == 0 ? n : coins.multiply(n).divide(contracts, Decimals.MC);
    }

    /** have 比 left 多幾顆；差一點點手續費不算。 */
    public static BigDecimal over(BigDecimal have, BigDecimal left) {
        BigDecimal over = have.subtract(left);
        return over.compareTo(have.multiply(TOLERANCE)) > 0 ? over : BigDecimal.ZERO;
    }

    /** 全部抵掉之後等於持有幾顆；負的是淨空。 */
    public BigDecimal net() {
        return spot.add(midSpot).subtract(hedged).subtract(signalShort);
    }

    private List<Hedge> of(Hedge.Kind k) {
        List<Hedge> out = new ArrayList<>();
        for (Hedge h : hedges) if (h.kind == k) out.add(h);
        return out;
    }

    /** 這種合約的那一筆（匯入過的話可能不只一筆，取第一筆）；沒有是 null。 */
    public Hedge first(Hedge.Kind k) {
        List<Hedge> all = of(k);
        return all.isEmpty() ? null : all.get(0);
    }

    /** 有兩筆以上的那種合約；沒有是 null。交易所只會有一筆，通常是匯入舊檔案重複了。 */
    public Hedge.Kind doubled() {
        for (Hedge.Kind k : Hedge.Kind.values()) if (of(k).size() > 1) return k;
        return null;
    }

    /** 有沒有這種合約的避險單。 */
    public boolean has(Hedge.Kind k) {
        return !of(k).isEmpty();
    }

    /** 這種合約合起來的強平價（估算）；沒有單或不會強平是 null。 */
    public BigDecimal liquidation(Hedge.Kind k) {
        return Hedge.liquidation(of(k));
    }

    /**
     * 訊號空單和 USDT 本位避險在交易所通常是同一個倉位：兩筆合起來、保證金只算避險那邊的強平價。
     * 這是保守的算法，全倉時就是這樣；沒有同時存在就是 null。
     */
    public BigDecimal mergedLiquidation() {
        BigDecimal usd = BigDecimal.ZERO, coins = signalShort, margin = usd;
        for (Trade t : shorts) usd = usd.add(t.notional());
        List<Hedge> same = of(Hedge.Kind.USDT);
        if (same.isEmpty() || shorts.isEmpty()) return null;
        for (Hedge h : same) {
            usd = usd.add(h.notional());
            coins = coins.add(h.coins());
            margin = margin.add(h.margin);
        }
        return Hedge.usdtLiquidation(usd, margin, coins);
    }

    /** 價格到這裡時，這種合約是不是已經被強平。 */
    public boolean dead(Hedge.Kind k, BigDecimal price) {
        BigDecimal liq = liquidation(k);
        return liq != null && price.compareTo(liq) >= 0;
    }

    public boolean dead(BigDecimal price) {
        return dead(Hedge.Kind.USDT, price) || dead(Hedge.Kind.COIN, price);
    }

    /** 如果和訊號空單併成一個倉位、又沒有另外加保證金，這個價格是不是已經被強平。 */
    public boolean mergedDead(BigDecimal price) {
        BigDecimal liq = mergedLiquidation();
        return liq != null && price.compareTo(liq) >= 0;
    }

    /** 已經漲到使用者自己設的「收掉」價。 */
    public boolean pastPlan(BigDecimal price) {
        for (Hedge h : hedges) if (h.closeAbove != null && price.compareTo(h.closeAbove) >= 0) return true;
        return false;
    }

    /** 收盤之後才知道的：這段時間的高點碰過什麼。照要緊的順序。 */
    public enum Touched { LIQUIDATION, PLAN, MERGED, NONE }

    /** 給一個時間，回傳那之後最高到過多少；不知道是 null。 */
    public interface High {
        BigDecimal since(long at);
    }

    /**
     * 價格衝上去又掉回來，交易所已經強平或照計畫平掉，只看現價看不出來。
     * 每一筆從開倉、加開、或使用者上次確認之後算起。
     */
    public Touched touched(High high) {
        boolean plan = false;
        for (Hedge.Kind k : Hedge.Kind.values()) {
            long at = 0;
            for (Hedge h : of(k)) at = Math.max(at, h.watchedSince());
            if (at > 0 && reached(high.since(at), liquidation(k))) return Touched.LIQUIDATION;
        }
        for (Hedge h : hedges) plan |= reached(high.since(h.watchedSince()), h.closeAbove);
        if (plan) return Touched.PLAN;
        BigDecimal both = mergedLiquidation();
        if (both == null) return Touched.NONE;
        long at = 0;
        for (Hedge h : of(Hedge.Kind.USDT)) at = Math.max(at, h.watchedSince());
        for (Trade t : shorts) at = Math.max(at, t.openedAt);
        return reached(high.since(at), both) ? Touched.MERGED : Touched.NONE;
    }

    private static boolean reached(BigDecimal high, BigDecimal line) {
        return high != null && line != null && high.compareTo(line) >= 0;
    }

    /** 避險空單現在平掉的賺賠，換成 USDT。 */
    public BigDecimal hedgePnl(BigDecimal price) {
        BigDecimal sum = BigDecimal.ZERO;
        for (Hedge h : hedges) sum = sum.add(h.usdt(h.pnl(price, dead(h.kind, price)), price));
        return sum;
    }

    /** 長期現貨現在賣掉的賺賠。 */
    public BigDecimal spotPnl(BigDecimal price) {
        BigDecimal sum = BigDecimal.ZERO;
        for (Trade t : longTerm) sum = sum.add(t.pnlAt(price));
        return sum;
    }

    /** 價格到 price 時，長期現貨加避險空單一共值多少 USDT。 */
    public BigDecimal value(BigDecimal price) {
        return spot.multiply(price).add(hedgePnl(price));
    }
}
