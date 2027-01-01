package tw.tradegate.core.ledger;

import tw.tradegate.core.Keep;
import tw.tradegate.core.Holding;
import tw.tradegate.rules.Direction;
import tw.tradegate.rules.Market;
import tw.tradegate.rules.Sizing;
import tw.tradegate.rules.Strategy;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * 一筆模擬單，不可變；改動由 Ledger 產生新的一筆。
 * 賺賠、R 都從這裡的欄位現算，不另外存，免得兩邊對不上。
 */
public final class Trade {
    public enum ExitReason { STOP_HIT, STOP_PASSED, TARGET, MANUAL, REBALANCE,
        /** 幣本位避險虧掉的幣，從長期現貨扣掉。 */
        HEDGE_LOSS }

    /** 止損在 at 這個時間變成 price。第一筆是初始止損。 */
    public static final class StopMove {
        public final BigDecimal price;
        public final long at;

        StopMove(BigDecimal price, long at) {
            this.price = price;
            this.at = at;
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof StopMove && ((StopMove) o).price.equals(price) && ((StopMove) o).at == at;
        }

        @Override
        public int hashCode() {
            return price.hashCode() * 31 + Long.hashCode(at);
        }
    }

    /** 建立與修改時用的可變欄位，只在這個套件裡流通。 */
    static final class Fields {
        String id, symbol, note = "", from, hedge;
        Strategy strategy;
        Market market;
        Direction direction;
        BigDecimal entry, qty, costRate, equity;
        long openedAt;
        double risk;
        Double rewardRisk;
        List<StopMove> stops = new ArrayList<>();
        List<Violation> violations = new ArrayList<>();
        BigDecimal exit;
        Long closedAt;
        ExitReason exitReason;
        Keep keep = Keep.RULE;
    }

    public final String id, symbol;
    public final Strategy strategy;
    public final Market market;
    public final Direction direction;
    public final BigDecimal entry, qty;
    /** 進場時間（UTC 毫秒）。 */
    public final long openedAt;
    /** 進場當時的來回成本率。存下來，以後改了成本設定，舊的賺賠也不會變。 */
    public final BigDecimal costRate;
    /** 進場時的總資金。 */
    public final BigDecimal equity;
    /** 進場時設定的風險%，減半之後；長期是 0。 */
    public final double risk;
    /** 使用者想要的盈虧比；長期是 null。 */
    public final Double rewardRisk;
    /** 初始止損在第一個；長期是空的。 */
    public final List<StopMove> stops;
    public final List<Violation> violations;
    /** 還沒出場時三個都是 null。 */
    public final BigDecimal exit;
    public final Long closedAt;
    public final ExitReason exitReason;
    public final String note;
    /** 從哪一筆分出來的；不是分出來的是 null。匯入時靠它認出「另一支手機賣掉的就是這一筆的一部分」。 */
    final String from;
    /** 幣本位平倉時，因為哪一筆避險單而買進或賣掉的；不是就是 null。 */
    final String hedge;
    /** 長期現貨裡，使用者說要自己長抱、不照規則賣的：不提醒賣出，也不算進長期成績。 */
    public final boolean own;
    public final Keep keep;

    Trade(Fields f) {
        id = f.id;
        symbol = f.symbol;
        strategy = f.strategy;
        market = f.market;
        direction = f.direction;
        entry = f.entry;
        qty = f.qty;
        openedAt = f.openedAt;
        costRate = f.costRate;
        equity = f.equity;
        risk = f.risk;
        rewardRisk = f.rewardRisk;
        stops = Collections.unmodifiableList(new ArrayList<>(f.stops));
        violations = Collections.unmodifiableList(new ArrayList<>(f.violations));
        exit = f.exit;
        closedAt = f.closedAt;
        exitReason = f.exitReason;
        note = f.note;
        from = f.from;
        hedge = f.hedge;
        keep = f.keep;
        own = keep.own();
    }

    Fields edit() {
        Fields f = new Fields();
        f.id = id;
        f.symbol = symbol;
        f.strategy = strategy;
        f.market = market;
        f.direction = direction;
        f.entry = entry;
        f.qty = qty;
        f.openedAt = openedAt;
        f.costRate = costRate;
        f.equity = equity;
        f.risk = risk;
        f.rewardRisk = rewardRisk;
        f.stops.addAll(stops);
        f.violations.addAll(violations);
        f.exit = exit;
        f.closedAt = closedAt;
        f.exitReason = exitReason;
        f.note = note;
        f.from = from;
        f.hedge = hedge;
        f.keep = keep;
        return f;
    }

    public boolean isOpen() {
        return exit == null;
    }

    /** 長期沒有止損，是 null。 */
    public BigDecimal initialStop() {
        return stops.isEmpty() ? null : stops.get(0).price;
    }

    public BigDecimal currentStop() {
        return stops.isEmpty() ? null : stops.get(stops.size() - 1).price;
    }

    /** 這個止損比現在的更不利（會記成違規）；長期沒有止損，是 false。 */
    public boolean widens(BigDecimal stop) {
        return !stops.isEmpty() && Ledger.worse(direction, stop, currentStop());
    }

    public BigDecimal notional() {
        return entry.multiply(qty);
    }

    private BigDecimal halfCost(BigDecimal price) {
        return price.multiply(qty).multiply(costRate).multiply(new BigDecimal("0.5"));
    }

    /**
     * 碰到初始止損預計虧多少，含成本；長期是 null。
     * 和 Sizing.lossAtStop 同一個算法：來回成本都用進場名目估。
     */
    public BigDecimal plannedLoss() {
        if (stops.isEmpty()) return null;
        return entry.subtract(initialStop()).abs().multiply(qty).add(notional().multiply(costRate));
    }

    /** 以 price 出場的賺賠（USDT）：一半成本算在進場金額，一半算在出場金額。不含資金費率。 */
    public BigDecimal pnlAt(BigDecimal price) {
        BigDecimal move = direction == Direction.LONG ? price.subtract(entry) : entry.subtract(price);
        return move.multiply(qty).subtract(halfCost(entry)).subtract(halfCost(price));
    }

    /** 還沒出場是 null。 */
    public BigDecimal pnl() {
        return exit == null ? null : pnlAt(exit);
    }

    /**
     * 賺賠是初始預計虧損的幾倍；還沒出場或長期是 null。
     * 剛好在止損出場時會非常接近 -1 但不等於，因為出場成本是用真正的出場價算。
     */
    public Double r() {
        return exit == null ? null : rAt(exit);
    }

    /** 以 price 出場會是幾倍；長期是 null。 */
    public Double rAt(BigDecimal price) {
        if (stops.isEmpty()) return null;
        return pnlAt(price).divide(plannedLoss(), Decimals.MC).doubleValue();
    }

    /**
     * 占用的風險額度：進場時的風險%，到出場都不變；長期是 0。
     * 部位開得比算出來的大時，用實際會虧的比例，不然超大的單看起來還是只占 0.5%。
     */
    public double occupiedRisk() {
        BigDecimal loss = plannedLoss();
        if (loss == null) return 0;
        double actual = loss.divide(equity, Decimals.MC).doubleValue();
        return actual > risk * (1 + 1e-9) ? actual : risk;
    }

    /** 占用的現金：現貨是買進金額，合約是保證金，都加上進場成本。 */
    public BigDecimal cashUsed() {
        BigDecimal base = notional();
        if (market == Market.FUTURES) {
            // 和 Sizing 用同一種算法，槓桿才不會在邊界上差一級
            double e = entry.doubleValue(), d = Math.abs(e - initialStop().doubleValue()) / e;
            base = base.divide(BigDecimal.valueOf(Sizing.leverage(d)), Decimals.MC);
        }
        return base.add(halfCost(entry));
    }

    /** 長期的 stop 是 NaN。 */
    Holding holding() {
        BigDecimal stop = currentStop();
        return new Holding(id, symbol, strategy, market, direction, entry.doubleValue(), qty.doubleValue(),
                stop == null ? Double.NaN : stop.doubleValue(), occupiedRisk(), cashUsed().doubleValue(), openedAt,
                stops.isEmpty() ? openedAt : stops.get(stops.size() - 1).at, keep);
    }

    private List<Object> all() {
        return Arrays.asList(id, symbol, strategy, market, direction, entry, qty, openedAt, costRate, equity, risk,
                rewardRisk, stops, violations, exit, closedAt, exitReason, note, from, hedge, keep);
    }

    /** 每個欄位都一樣才算一樣；匯入時靠這個分辨「重複」和「衝突」。 */
    @Override
    public boolean equals(Object o) {
        return o instanceof Trade && ((Trade) o).all().equals(all());
    }

    @Override
    public int hashCode() {
        return all().hashCode();
    }
}
