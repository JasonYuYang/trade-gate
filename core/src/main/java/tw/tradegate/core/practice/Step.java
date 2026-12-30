package tw.tradegate.core.practice;

import tw.tradegate.rules.MidTermReplay.Exit;

/** 播放一天的結果。價格都是換算過的。 */
public final class Step {
    public final Candle candle;
    /** 盤中有沒有碰到昨天留下的止損。 */
    public final boolean stopHit;
    /** 開盤就越過止損，所以成交在開盤價，比止損差。 */
    public final boolean gapped;
    /** 今天盤中掛著的止損。 */
    public final double stopBefore;
    /** 收盤後要改掛的止損；已出場就和 stopBefore 相同。 */
    public final double stopAfter;
    /** 收盤後新的止損已經越過現價，掛不出去：要說「直接出場」，不是「移到 X」。播放會在下一天開盤出場。 */
    public final boolean stopPassed;
    /** 還沒出場是 OPEN，這時 exitPrice 是 NaN。 */
    public final Exit exit;
    public final double exitPrice;

    Step(Candle candle, boolean gapped, double stopBefore, double stopAfter, boolean stopPassed,
         Exit exit, double exitPrice) {
        this.candle = candle;
        this.stopHit = exit == Exit.STOP;
        this.gapped = gapped;
        this.stopBefore = stopBefore;
        this.stopAfter = stopAfter;
        this.stopPassed = stopPassed;
        this.exit = exit;
        this.exitPrice = exitPrice;
    }
}
