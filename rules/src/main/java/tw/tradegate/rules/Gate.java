package tw.tradegate.rules;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 有訊號之後：可以開、減半開、不開，以及每一條理由。
 *
 * 讀不到的資料（null）不當成 0，也不當成「沒事」。它只可能讓結果更嚴，
 * 所以已知條件已經足夠「不開」時照樣不開；否則回 UNKNOWN（無法判斷）。
 */
public final class Gate {
    private Gate() {}

    public enum Decision { OPEN, HALF, NO_OPEN, UNKNOWN }

    public enum Reason {
        // 直接不開
        STOP_TOO_CLOSE, FUNDING_NEGATIVE_NO_SHORT, STOP_LINE,
        // 減半條件
        HIGH_VOL, WIDE_STOP, FUNDING_HIGH, EVENT_SOON, DRAWDOWN_HALF,
        // 缺資料
        FUNDING_MISSING, EVENT_UNKNOWN, VOL_MISSING
    }

    public static final class Input {
        public Strategy strategy;
        public Direction direction;
        public double stopDist;
        /** 30 日年化波動；算不出來是 null。 */
        public Double vol30;
        /** 7 日平均資金費率（每 8 小時）；未取得是 null。 */
        public Double funding7d;
        /** 24 小時內有沒有 FOMC、CPI、非農；行事曆未取得是 null。 */
        public Boolean eventWithin24h;
        public DrawdownLines.Level drawdown = DrawdownLines.Level.NORMAL;
    }

    public static final class Result {
        public final Decision decision;
        public final List<Reason> blocks, halvings, unknowns;

        Result(Decision decision, List<Reason> blocks, List<Reason> halvings, List<Reason> unknowns) {
            this.decision = decision;
            this.blocks = Collections.unmodifiableList(blocks);
            this.halvings = Collections.unmodifiableList(halvings);
            this.unknowns = Collections.unmodifiableList(unknowns);
        }
    }

    public static Result decide(Input in) {
        if (in.strategy != Strategy.MID && in.strategy != Strategy.SHORT) {
            throw new IllegalArgumentException("gate is for futures strategies only");
        }
        boolean mid = in.strategy == Strategy.MID;
        boolean isLong = in.direction == Direction.LONG;
        List<Reason> blocks = new ArrayList<>(), halves = new ArrayList<>(), unknowns = new ArrayList<>();

        if (mid ? MidTerm.stopTooClose(in.stopDist) : ShortTerm.stopTooClose(in.stopDist)) blocks.add(Reason.STOP_TOO_CLOSE);
        if (in.drawdown == DrawdownLines.Level.STOP) blocks.add(Reason.STOP_LINE);

        if (in.vol30 == null) unknowns.add(Reason.VOL_MISSING);
        else if (in.vol30 > RuleConfig.HALF_VOL) halves.add(Reason.HIGH_VOL);

        if (mid && in.stopDist > RuleConfig.HALF_MID_STOP_DIST) halves.add(Reason.WIDE_STOP);

        // 資金費率：做多看是不是太高；短期做空看是不是負的；中期做空用不到
        boolean fundingMatters = isLong || !mid;
        if (fundingMatters) {
            if (in.funding7d == null) unknowns.add(Reason.FUNDING_MISSING);
            else if (isLong) {
                if (in.funding7d >= (mid ? RuleConfig.HALF_MID_FUNDING : RuleConfig.HALF_SHORT_FUNDING)) {
                    halves.add(Reason.FUNDING_HIGH);
                }
            } else if (in.funding7d < 0) blocks.add(Reason.FUNDING_NEGATIVE_NO_SHORT);
        }

        if (in.eventWithin24h == null) unknowns.add(Reason.EVENT_UNKNOWN);
        else if (in.eventWithin24h) halves.add(Reason.EVENT_SOON);

        if (in.drawdown == DrawdownLines.Level.HALF) halves.add(Reason.DRAWDOWN_HALF);

        Decision d;
        if (!blocks.isEmpty() || halves.size() >= RuleConfig.HALF_CONDITIONS_NO_OPEN) d = Decision.NO_OPEN;
        else if (!unknowns.isEmpty()) d = Decision.UNKNOWN;
        else d = halves.isEmpty() ? Decision.OPEN : Decision.HALF;
        return new Result(d, blocks, halves, unknowns);
    }
}
