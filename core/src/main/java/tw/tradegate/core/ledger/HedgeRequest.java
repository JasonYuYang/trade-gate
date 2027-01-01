package tw.tradegate.core.ledger;

import java.math.BigDecimal;

/** 開一筆避險空單要填的東西。 */
public final class HedgeRequest {
    public String symbol;
    public Hedge.Kind kind;
    public BigDecimal entry;
    /** USDT 本位是顆數，幣本位是整數張。 */
    public BigDecimal size;
    /** USDT 本位是 USDT，幣本位是顆數。 */
    public BigDecimal margin;
    /** 漲到多少就收掉；可以不填。 */
    public BigDecimal closeAbove;
    public long openedAt;
    public String note;
}
