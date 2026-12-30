package tw.tradegate.rules;

import java.math.BigDecimal;

/** 幣安對一個交易對的下單限制。 */
public final class Filters {
    public final BigDecimal stepSize, minQty, minNotional;

    public Filters(BigDecimal stepSize, BigDecimal minQty, BigDecimal minNotional) {
        if (stepSize.signum() <= 0) throw new IllegalArgumentException("stepSize must be positive");
        this.stepSize = stepSize;
        this.minQty = minQty;
        this.minNotional = minNotional;
    }
}
