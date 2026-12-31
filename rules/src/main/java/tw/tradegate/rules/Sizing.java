package tw.tradegate.rules;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * 倉位。
 *
 * 名目 = min(總資金 × 風險% ÷ (d + 成本), 總資金 × 0.5, 剩餘名目額度, 可用現金買得起的)
 * 數量 = 名目 ÷ 價格，依數量級距向下取整，不會自動調高
 * 合約：顯示槓桿 = max(1, floor(min(3, 1 ÷ (2d + 1%))))，逐倉保證金 = 名目 ÷ 顯示槓桿
 * 現貨：固定 1 倍，沒有保證金和強平價
 */
public final class Sizing {
    private Sizing() {}

    public static final class Input {
        public Market market = Market.FUTURES;
        public Direction direction;
        public double equity;
        /** 已經處理過減半的風險%（見 Limits.effectiveRisk）。 */
        public double risk;
        public double entry, stop;
        /** 已經用掉的錢：未結束現貨單的成本＋合約保證金。可用現金 = 總資金 − 這個。 */
        public double cashUsed;
        /** 未結束合約單的名目合計。 */
        public double futuresNotionalUsed;
        public Filters filters;
        public double maintMargin = RuleConfig.MAINT_MARGIN_ESTIMATE;

        Input copy() {
            Input c = new Input();
            c.market = market;
            c.direction = direction;
            c.equity = equity;
            c.risk = risk;
            c.entry = entry;
            c.stop = stop;
            c.cashUsed = cashUsed;
            c.futuresNotionalUsed = futuresNotionalUsed;
            c.filters = filters;
            c.maintMargin = maintMargin;
            return c;
        }
    }

    public static final class Result {
        public final double stopDist;
        public final BigDecimal qty;
        public final double notional;
        /** 現貨固定是 1。 */
        public final int leverage;
        /** 逐倉保證金；現貨是 NaN。 */
        public final double margin;
        /** 碰到止損大約虧多少，含成本。 */
        public final double lossAtStop;
        /** 逐倉強平價的估算；現貨和 1 倍做多沒有，是 NaN。 */
        public final double liquidation;
        /** 資金不足，跳過。 */
        public final boolean tooSmall;
        /** 資金不足時，總資金至少要多少 USDT（往上取整）；夠的時候是 0。 */
        public final double requiredCapital;

        Result(double stopDist, BigDecimal qty, double notional, int leverage, double margin,
               double lossAtStop, double liquidation, boolean tooSmall, double requiredCapital) {
            this.stopDist = stopDist;
            this.qty = qty;
            this.notional = notional;
            this.leverage = leverage;
            this.margin = margin;
            this.lossAtStop = lossAtStop;
            this.liquidation = liquidation;
            this.tooSmall = tooSmall;
            this.requiredCapital = requiredCapital;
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
        if (in.market == Market.SPOT && !isLong) throw new IllegalArgumentException("spot is long only");
        BigDecimal qty = quantity(in);
        boolean small = !placeable(in, qty);
        double d = dist(in), q = qty.doubleValue(), notional = q * in.entry;
        double loss = notional * (d + in.market.cost());
        double margin = Double.NaN, liq = Double.NaN;
        int lev = 1;
        if (in.market == Market.FUTURES) {
            lev = leverage(d);
            margin = notional / lev;
            if (q > 0) {
                double v = isLong ? (notional - margin) / (q * (1 - in.maintMargin))
                        : (notional + margin) / (q * (1 + in.maintMargin));
                if (v > 0) liq = v;
            }
        }
        return new Result(d, qty, notional, lev, margin, loss, liq, small, small ? requiredCapital(in) : 0);
    }

    private static double dist(Input in) {
        return Math.abs(in.entry - in.stop) / in.entry;
    }

    /** 每 1 USDT 名目要占用多少現金：現貨是全額加進場成本，合約是保證金加進場成本。 */
    private static double cashPerNotional(Input in) {
        double base = in.market == Market.SPOT ? 1 : 1.0 / leverage(dist(in));
        return base + in.market.cost() / 2;
    }

    private static BigDecimal quantity(Input in) {
        double want = Math.min(in.equity * in.risk / (dist(in) + in.market.cost()),
                in.equity * RuleConfig.SINGLE_NOTIONAL_CAP);
        want = Math.min(want, (in.equity - in.cashUsed) / cashPerNotional(in));
        if (in.market == Market.FUTURES) {
            want = Math.min(want, in.equity * RuleConfig.TOTAL_NOTIONAL_CAP - in.futuresNotionalUsed);
        }
        if (!(want > 0)) return BigDecimal.ZERO;
        BigDecimal step = in.filters.stepSize;
        return BigDecimal.valueOf(want / in.entry).divide(step, 0, RoundingMode.DOWN).multiply(step);
    }

    /** 買得進，而且現貨的止損單也要掛得出去（扣掉用幣付的手續費之後，賣出金額仍達最小名目）。 */
    private static boolean placeable(Input in, BigDecimal qty) {
        Filters f = in.filters;
        if (qty.compareTo(f.minQty) < 0 || value(qty, in.entry).compareTo(f.minNotional) < 0) return false;
        if (in.market == Market.FUTURES) return true;
        BigDecimal sellable = qty.multiply(BigDecimal.valueOf(1 - RuleConfig.SPOT_FEE))
                .divide(f.stepSize, 0, RoundingMode.DOWN).multiply(f.stepSize);
        return sellable.compareTo(f.minQty) >= 0 && value(sellable, in.stop).compareTo(f.minNotional) >= 0;
    }

    private static BigDecimal value(BigDecimal qty, double price) {
        return qty.multiply(BigDecimal.valueOf(price));
    }

    /**
     * 其他條件不變，總資金至少要多少才下得了最小的一筆。
     * 已經占用的現金和合約名目也要算進去，不然會說出比使用者現有的還少的數字。
     */
    private static double requiredCapital(Input in) {
        Filters f = in.filters;
        double worst = in.market == Market.SPOT ? Math.min(in.entry, in.stop) : in.entry;
        BigDecimal need = f.minNotional.divide(BigDecimal.valueOf(worst), 12, RoundingMode.UP).max(f.minQty);
        // 現貨賣出時少了手續費那一份，先補上；從這裡開始找只差一兩格，不會一格一格加上百萬次
        if (in.market == Market.SPOT) need = need.divide(BigDecimal.valueOf(1 - RuleConfig.SPOT_FEE), 12, RoundingMode.UP);
        BigDecimal q = need.divide(f.stepSize, 0, RoundingMode.UP).multiply(f.stepSize);
        while (!placeable(in, q)) q = q.add(f.stepSize);
        double n = q.doubleValue() * in.entry;
        double cap = Math.max(n * (dist(in) + in.market.cost()) / in.risk, n / RuleConfig.SINGLE_NOTIONAL_CAP);
        cap = Math.max(cap, in.cashUsed + n * cashPerNotional(in));
        if (in.market == Market.FUTURES) {
            cap = Math.max(cap, (in.futuresNotionalUsed + n) / RuleConfig.TOTAL_NOTIONAL_CAP);
        }
        // 往上取整到 1 USDT；剛好卡在邊界時再加 1，保證照這個數字真的下得了
        Input probe = in.copy();
        probe.equity = Math.ceil(cap);
        while (!placeable(probe, quantity(probe))) {
            // 風險% 極小時本金會大到加 1 也不變，改加最小的一格，不然停不下來
            probe.equity += Math.max(1, probe.equity * 1e-12);
        }
        return probe.equity;
    }
}
