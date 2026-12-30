package tw.tradegate.core.practice;

import tw.tradegate.rules.Bar;
import tw.tradegate.rules.Direction;
import tw.tradegate.rules.MidTerm;
import tw.tradegate.rules.MidTermReplay.Exit;

/**
 * 播放中的一筆，用真實價格算。出場順序和 MidTermReplay 相同，測試會逐筆比對。
 * 不直接用 MidTermReplay，是因為使用者可以開規則不開的單。
 */
final class Position {
    final Direction dir;
    final double entry, initialStop;
    double stop;
    Exit exit = Exit.OPEN;
    /** 還沒出場時是最近一根收盤價，資料播完就用它估算。 */
    double exitPrice;
    long exitTime;

    Position(Direction dir, double entry, double stop) {
        this.dir = dir;
        this.entry = entry;
        this.initialStop = this.stop = stop;
        this.exitPrice = entry;
    }

    /** @param r 這一天收盤的指標；止損是否碰到只看昨天留下的止損 */
    void next(Bar b, MidTerm.Reading r) {
        exitTime = b.openTime;
        boolean isLong = dir == Direction.LONG;
        if (isLong ? b.low <= stop : b.high >= stop) {
            exit = Exit.STOP;
            // 開盤已經越過止損，只能成交在開盤價
            exitPrice = isLong ? Math.min(b.open, stop) : Math.max(b.open, stop);
            return;
        }
        exitPrice = b.close;
        if (r.direction() != null && r.direction() != dir) {
            exit = Exit.REVERSE_SIGNAL;
            return;
        }
        stop = MidTerm.trailStop(dir, stop, r.stop);
    }

    /** 扣掉來回成本後，賺賠是初始風險的幾倍。 */
    double netR(double cost) {
        double move = (exitPrice - entry) / entry;
        double dist = Math.abs(entry - initialStop) / entry;
        return ((dir == Direction.LONG ? move : -move) - cost) / dist;
    }
}
