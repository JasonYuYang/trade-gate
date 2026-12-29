package tw.tradegate.rules;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** K 棒的收盤判斷與完整性檢查。「現在」由呼叫的人傳進來，這裡不讀時鐘。 */
public final class Bars {
    private Bars() {}

    public enum Problem { OK, EMPTY, MISALIGNED, DUPLICATE, GAP, OUT_OF_ORDER, BAD_PRICE, STALE }

    /** 以收盤時間判斷：過了這根的最後一毫秒才算收盤。 */
    public static boolean closed(Bar b, long now) {
        return now > b.closeTime;
    }

    /**
     * 只留已收盤的。只會拿掉結尾還沒收盤的；中間不會動，缺口留給 check 抓。
     */
    public static List<Bar> closedOnly(List<Bar> bars, long now) {
        int end = bars.size();
        while (end > 0 && !closed(bars.get(end - 1), now)) end--;
        return Collections.unmodifiableList(new ArrayList<>(bars.subList(0, end)));
    }

    /**
     * 開盤時間必須對齊週期、一根接一根。任何缺漏、重複或中斷都不能產生訊號。
     */
    public static Problem check(List<Bar> bars, long interval) {
        if (bars.isEmpty()) return Problem.EMPTY;
        for (int i = 0; i < bars.size(); i++) {
            Bar b = bars.get(i);
            if (Math.floorMod(b.openTime, interval) != 0) return Problem.MISALIGNED;
            if (!(b.open > 0 && b.low > 0 && b.high >= b.low && b.close >= b.low && b.close <= b.high
                    && b.open >= b.low && b.open <= b.high)
                    || Double.isInfinite(b.high)) return Problem.BAD_PRICE;
            if (i == 0) continue;
            long step = b.openTime - bars.get(i - 1).openTime;
            if (step == 0) return Problem.DUPLICATE;
            if (step < 0) return Problem.OUT_OF_ORDER;
            if (step != interval) return Problem.GAP;
        }
        return Problem.OK;
    }

    /**
     * 最後一根已收盤的，是不是「現在」之前最近應該收盤的那一根。
     * 不是的話資料是舊的，不能當成今天的訊號。
     */
    public static Problem checkFresh(List<Bar> closedBars, long interval, long now) {
        Problem p = check(closedBars, interval);
        if (p != Problem.OK) return p;
        long expectedOpen = Math.floorDiv(now, interval) * interval - interval;
        return closedBars.get(closedBars.size() - 1).openTime == expectedOpen ? Problem.OK : Problem.STALE;
    }
}
