package tw.tradegate.core.practice;

import tw.tradegate.rules.Direction;
import tw.tradegate.rules.MidTermReplay.Exit;

/** 播完才揭曉的真實資料。這裡的價格是真實價格，時間是那根日線的開盤時間（UTC 毫秒）。 */
public final class Reveal {
    public final String symbol;
    /** 題目第 -120 天、第 0 天，以及播放到的最後一天。 */
    public final long firstTime, decisionTime, lastTime;
    /** 出題日收盤價。 */
    public final double decisionClose;
    /** 使用者那筆；沒有開是 null。 */
    public final Trade yours;
    /** 規則那筆；規則不開是 null。 */
    public final Trade rules;

    Reveal(String symbol, long firstTime, long decisionTime, long lastTime, double decisionClose,
           Trade yours, Trade rules) {
        this.symbol = symbol;
        this.firstTime = firstTime;
        this.decisionTime = decisionTime;
        this.lastTime = lastTime;
        this.decisionClose = decisionClose;
        this.yours = yours;
        this.rules = rules;
    }

    public static final class Trade {
        public final Direction direction;
        public final double entry, initialStop, finalStop;
        /** OPEN 表示資料播完還沒出場，exitPrice 是最後收盤價，netR 只是估算。 */
        public final Exit exit;
        public final double exitPrice;
        public final long exitTime;
        /** 來回成本（比例）。 */
        public final double cost;
        /** 扣掉成本後賺賠幾倍風險。 */
        public final double netR;

        Trade(Position p, double cost) {
            direction = p.dir;
            entry = p.entry;
            initialStop = p.initialStop;
            finalStop = p.stop;
            exit = p.exit;
            exitPrice = p.exitPrice;
            exitTime = p.exitTime;
            this.cost = cost;
            netR = p.netR(cost);
        }
    }
}
