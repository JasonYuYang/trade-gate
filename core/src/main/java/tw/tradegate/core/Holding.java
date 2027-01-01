package tw.tradegate.core;

import tw.tradegate.rules.Direction;
import tw.tradegate.rules.Market;
import tw.tradegate.rules.Strategy;

/** 一筆還沒結束的模擬單，給畫面和額度計算用。由帳本產生。 */
public final class Holding {
    public final String id, symbol;
    public final Strategy strategy;
    public final Market market;
    public final Direction direction;
    public final double entry, qty;
    /** 目前掛著的止損。 */
    public final double stop;
    /** 進場時的風險%（減半後），到出場都不變。 */
    public final double risk;
    /** 現貨是買進金額加手續費，合約是保證金加手續費。 */
    public final double cashUsed;
    /** 進場時間、目前這個止損設定的時間（UTC 毫秒）。 */
    public final long openedAt, stopSetAt;
    /** 長期現貨怎麼抱；own 是自己長抱、不照規則賣的。 */
    public final Keep keep;
    public final boolean own;

    public Holding(String id, String symbol, Strategy strategy, Market market, Direction direction,
                   double entry, double qty, double stop, double risk, double cashUsed, long openedAt,
                   long stopSetAt) {
        this(id, symbol, strategy, market, direction, entry, qty, stop, risk, cashUsed, openedAt, stopSetAt, Keep.RULE);
    }

    public Holding(String id, String symbol, Strategy strategy, Market market, Direction direction,
                   double entry, double qty, double stop, double risk, double cashUsed, long openedAt,
                   long stopSetAt, Keep keep) {
        this.keep = keep;
        this.own = keep.own();
        this.id = id;
        this.symbol = symbol;
        this.strategy = strategy;
        this.market = market;
        this.direction = direction;
        this.entry = entry;
        this.qty = qty;
        this.stop = stop;
        this.risk = risk;
        this.cashUsed = cashUsed;
        this.openedAt = openedAt;
        this.stopSetAt = stopSetAt;
    }

    public double notional() {
        return entry * qty;
    }
}
