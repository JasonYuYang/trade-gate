package tw.tradegate.rules;

import java.util.ArrayList;
import java.util.List;

/** 單獨一筆的限制。風險額度、同幣持倉和資金要和別筆一起看，在 Allocator。 */
public final class Limits {
    private Limits() {}

    public enum Block { RISK_ABOVE_CAP, REWARD_RISK_LOW, REWARD_RISK_HIGH, CHASE }

    public static final class Input {
        public Strategy strategy;
        /** 使用者填的單筆風險（0.005 表示 0.5%），減半之前。 */
        public double risk = RuleConfig.DEFAULT_RISK;
        public double rewardRisk;
        public double signalClose, stop;
        /** 現價；做空用合約價。未取得是 null，這時不檢查「不追」，呼叫的人要標示無法判斷。 */
        public Double price;
    }

    /** 減半時先把風險% 減半。 */
    public static double effectiveRisk(double risk, boolean halved) {
        return halved ? risk / 2 : risk;
    }

    public static double riskCap(Strategy s) {
        return s == Strategy.MID ? RuleConfig.MID_RISK_CAP : RuleConfig.SHORT_RISK_CAP;
    }

    /** 現價離訊號收盤，超過「訊號收盤到止損距離」的 25% 就不追。剛好 25% 可以。 */
    public static boolean chasing(double signalClose, double stop, double price) {
        return Math.abs(price - signalClose) > RuleConfig.CHASE_LIMIT * Math.abs(signalClose - stop);
    }

    public static List<Block> check(Input in) {
        List<Block> out = new ArrayList<>();
        if (in.risk > riskCap(in.strategy) + 1e-12) out.add(Block.RISK_ABOVE_CAP);
        if (in.rewardRisk < RuleConfig.MIN_REWARD_RISK) out.add(Block.REWARD_RISK_LOW);
        if (in.rewardRisk > RuleConfig.MAX_REWARD_RISK) out.add(Block.REWARD_RISK_HIGH);
        if (in.price != null && chasing(in.signalClose, in.stop, in.price)) out.add(Block.CHASE);
        return out;
    }
}
