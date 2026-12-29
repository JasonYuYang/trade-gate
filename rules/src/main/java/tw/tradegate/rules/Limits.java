package tw.tradegate.rules;

import java.util.ArrayList;
import java.util.List;

/** 帳戶限制：通過訊號和減半條件之後，這一筆還能不能開。 */
public final class Limits {
    private Limits() {}

    public enum Block { RISK_ABOVE_CAP, TOTAL_RISK, NO_NOTIONAL_LEFT, REWARD_RISK_LOW, REWARD_RISK_HIGH, CHASE }

    public static final class Input {
        public Strategy strategy;
        /** 使用者填的單筆風險（0.005 表示 0.5%），減半之前。 */
        public double risk = RuleConfig.DEFAULT_RISK;
        public boolean halved;
        /** 目前所有合約持倉的風險合計與名目合計，都以總資金的比例表示。 */
        public double openRisk, openNotional;
        public double rewardRisk;
        public double signalClose, stop, price;
    }

    /** 減半時先把風險% 減半。 */
    public static double effectiveRisk(double risk, boolean halved) {
        return halved ? risk / 2 : risk;
    }

    /** 還能用的名目額度（總資金的比例），不會小於 0。 */
    public static double notionalLeft(double openNotional) {
        return Math.max(0, RuleConfig.TOTAL_NOTIONAL_CAP - openNotional);
    }

    /** 現價離訊號收盤，超過「訊號收盤到止損距離」的 25% 就不追。剛好 25% 可以。 */
    public static boolean chasing(double signalClose, double stop, double price) {
        return Math.abs(price - signalClose) > RuleConfig.CHASE_LIMIT * Math.abs(signalClose - stop);
    }

    public static List<Block> check(Input in) {
        List<Block> out = new ArrayList<>();
        double cap = in.strategy == Strategy.MID ? RuleConfig.MID_RISK_CAP : RuleConfig.SHORT_RISK_CAP;
        double eps = 1e-12;
        if (in.risk > cap + eps) out.add(Block.RISK_ABOVE_CAP);
        if (in.openRisk + effectiveRisk(in.risk, in.halved) > RuleConfig.TOTAL_RISK_CAP + eps) out.add(Block.TOTAL_RISK);
        if (notionalLeft(in.openNotional) <= 0) out.add(Block.NO_NOTIONAL_LEFT);
        if (in.rewardRisk < RuleConfig.MIN_REWARD_RISK) out.add(Block.REWARD_RISK_LOW);
        if (in.rewardRisk > RuleConfig.MAX_REWARD_RISK) out.add(Block.REWARD_RISK_HIGH);
        if (chasing(in.signalClose, in.stop, in.price)) out.add(Block.CHASE);
        return out;
    }
}
