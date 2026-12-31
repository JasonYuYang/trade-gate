package tw.tradegate.rules;

import java.util.ArrayList;
import java.util.List;

/**
 * 用歷史日線逐日重跑中期規則，列出每一筆進出場。只用來核對規則和出題，不是績效保證。
 *
 * 做法（每一條都由使用者確認過）：
 * - 進場價＝訊號棒收盤價；止損距離 < 0.5% 不進。
 * - 進場隔天起，盤中碰到止損就出：做多看最低價，做空看最高價，以止損價出場；
 *   開盤已經越過止損，就以開盤價出場。
 * - 沒被止損的那天收盤，出現反向訊號就以收盤價平倉，不反手。
 *   （實際上不會發生：反向訊號收在 20 日極值，一定先越過中點的止損。留著是因為規則這樣寫。）
 * - 都沒有的話，收盤後用同一公式更新止損，只往有利方向移。
 * - 出場那一天不再進場；下一根日線起，條件成立就可以再進。
 *
 * 這裡不套用減半、帳戶限制和資金費率，只有規則本身。
 */
public final class MidTermReplay {
    private MidTermReplay() {}

    public enum Exit { STOP, REVERSE_SIGNAL, OPEN }

    public static final class Trade {
        public final Direction dir;
        public final long entryTime;
        public final double entryPrice, initialStop;
        /** 還沒出場時 exit 是 OPEN，exitTime 是 0，exitPrice 是 NaN。時間都是那根日線的開盤時間。 */
        public final Exit exit;
        public final long exitTime;
        public final double exitPrice;
        /** 目前（或出場當時）的止損。 */
        public final double stop;

        Trade(Direction dir, long entryTime, double entryPrice, double initialStop,
              Exit exit, long exitTime, double exitPrice, double stop) {
            this.dir = dir;
            this.entryTime = entryTime;
            this.entryPrice = entryPrice;
            this.initialStop = initialStop;
            this.exit = exit;
            this.exitTime = exitTime;
            this.exitPrice = exitPrice;
            this.stop = stop;
        }
    }

    /** @param allowShort 只有 BTC、ETH 可以做空（見 Markets）；其他幣傳 false */
    public static List<Trade> run(List<Bar> daily, boolean allowShort) {
        List<Trade> out = new ArrayList<>();
        Direction dir = null;
        long entryTime = 0;
        double entry = 0, initial = 0, stop = 0;
        for (int t = 0; t < daily.size(); t++) {
            Bar b = daily.get(t);
            MidTerm.Reading r = MidTerm.read(daily, t);
            if (dir != null) {
                boolean hit = dir == Direction.LONG ? b.low <= stop : b.high >= stop;
                if (hit) {
                    double px = dir == Direction.LONG ? Math.min(b.open, stop) : Math.max(b.open, stop);
                    out.add(new Trade(dir, entryTime, entry, initial, Exit.STOP, b.openTime, px, stop));
                    dir = null;
                    continue;
                }
                if (r.direction() != null && r.direction() != dir) {
                    out.add(new Trade(dir, entryTime, entry, initial, Exit.REVERSE_SIGNAL, b.openTime, b.close, stop));
                    dir = null;
                    continue;
                }
                stop = MidTerm.trailStop(dir, stop, r.stop);
                continue;
            }
            if (r.direction() != null && (allowShort || r.direction() == Direction.LONG)
                    && !MidTerm.stopTooClose(r.stopDist)) {
                dir = r.direction();
                entryTime = b.openTime;
                entry = r.close;
                initial = stop = r.stop;
            }
        }
        if (dir != null) out.add(new Trade(dir, entryTime, entry, initial, Exit.OPEN, 0, Double.NaN, stop));
        return out;
    }
}
