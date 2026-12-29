package tw.tradegate.rules;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * 倉位。
 *
 * 名目 = min(總資金 × 風險% ÷ (d + 0.16%), 總資金 × 0.5, 剩餘名目額度)
 * 數量 = 名目 ÷ 價格，依數量級距向下取整
 * 顯示槓桿 = max(1, floor(min(3, 1 ÷ (2d + 1%))))
 * 逐倉保證金 = 名目 ÷ 顯示槓桿
 */
public final class Sizing {
    private Sizing() {}

    public static final class Input {
        public double equity;
        /** 已經處理過減半的風險%（見 Limits.effectiveRisk）。 */
        public double risk;
        public Direction direction;
        public double entry, stop;
        /** 剩餘名目額度（金額，不是比例）。 */
        public double notionalLeft = Double.POSITIVE_INFINITY;
        /** 幣安永續的數量級距、最小數量、最小名目。 */
        public BigDecimal stepSize, minQty, minNotional;
        public double maintMargin = RuleConfig.MAINT_MARGIN_ESTIMATE;
    }

    public static final class Result {
        public final double stopDist;
        public final BigDecimal qty;
        public final double notional;
        public final int leverage;
        public final double margin;
        /** 碰到止損大約虧多少，含成本。 */
        public final double lossAtStop;
        /** 逐倉強平價的估算；1 倍做多沒有強平價，是 NaN。 */
        public final double liquidation;
        /** 低於最小下單量或最小名目：資金太小，不能下單。不會自動調高。 */
        public final boolean tooSmall;

        Result(double stopDist, BigDecimal qty, double notional, int leverage, double margin,
               double lossAtStop, double liquidation, boolean tooSmall) {
            this.stopDist = stopDist;
            this.qty = qty;
            this.notional = notional;
            this.leverage = leverage;
            this.margin = margin;
            this.lossAtStop = lossAtStop;
            this.liquidation = liquidation;
            this.tooSmall = tooSmall;
        }
    }

    public static int leverage(double stopDist) {
        return (int) Math.max(1, Math.floor(Math.min(RuleConfig.MAX_LEVERAGE,
                1 / (2 * stopDist + RuleConfig.LEVERAGE_BUFFER))));
    }

    public static Result size(Input in) {
        boolean isLong = in.direction == Direction.LONG;
        if (!(in.entry > 0) || !(in.stop > 0) || !(in.equity > 0) || !(in.risk > 0)
                || (isLong ? in.stop >= in.entry : in.stop <= in.entry)) {
            throw new IllegalArgumentException("stop must be on the losing side of entry");
        }
        double d = Math.abs(in.entry - in.stop) / in.entry;
        double want = Math.min(in.equity * in.risk / (d + RuleConfig.COST),
                Math.min(in.equity * RuleConfig.SINGLE_NOTIONAL_CAP, in.notionalLeft));
        BigDecimal qty = want <= 0 ? BigDecimal.ZERO
                : BigDecimal.valueOf(want / in.entry).divide(in.stepSize, 0, RoundingMode.DOWN).multiply(in.stepSize);
        double q = qty.doubleValue();
        double notional = q * in.entry;
        int lev = leverage(d);
        double margin = notional / lev;
        double loss = notional * (d + RuleConfig.COST);
        double liq = Double.NaN;
        if (q > 0) {
            if (isLong) {
                double v = (notional - margin) / (q * (1 - in.maintMargin));
                if (v > 0) liq = v;
            } else {
                liq = (notional + margin) / (q * (1 + in.maintMargin));
            }
        }
        boolean tooSmall = qty.compareTo(in.minQty) < 0 || BigDecimal.valueOf(notional).compareTo(in.minNotional) < 0;
        return new Result(d, qty, notional, lev, margin, loss, liq, tooSmall);
    }
}
