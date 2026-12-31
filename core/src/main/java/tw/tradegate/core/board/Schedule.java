package tw.tradegate.core.board;

import tw.tradegate.rules.RuleConfig;

/** 下一次該更新的時間。日線和 4 小時線都照 UTC 切，等於台北 08、12、16、20 點，和手機時區無關。 */
public final class Schedule {
    private Schedule() {}

    /** UTC 0、4、8、12 點，各晚 1 分鐘，讓幣安先把那根收好。 */
    private static final int[] UTC_HOURS = {0, 4, 8, 12};

    /** 嚴格晚於 now。 */
    public static long next(long now) {
        long day = Math.floorDiv(now, RuleConfig.DAY_MS) * RuleConfig.DAY_MS;
        for (int d = 0; ; d++) {
            for (int h : UTC_HOURS) {
                long t = day + d * RuleConfig.DAY_MS + h * RuleConfig.HOUR_MS + 60_000;
                if (t > now) return t;
            }
        }
    }
}
