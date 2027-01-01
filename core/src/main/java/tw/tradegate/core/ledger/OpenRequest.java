package tw.tradegate.core.ledger;

import tw.tradegate.rules.Allocator;
import tw.tradegate.rules.Direction;
import tw.tradegate.rules.Gate;
import tw.tradegate.rules.Market;
import tw.tradegate.rules.Strategy;

import java.math.BigDecimal;

/** 開一筆模擬單要填的東西。守門和分配的結果由呼叫的人帶進來，帳本不重算訊號。 */
public final class OpenRequest {
    public String symbol;
    public Strategy strategy;
    public Direction direction;
    /** 可以不填；填了就要和 Market.of 一致。 */
    public Market market;
    public BigDecimal entry, qty;
    /** 長期要留 null。 */
    public BigDecimal stop;
    /** 進場時間（UTC 毫秒），不能在未來。 */
    public long openedAt;
    /** 進場時的總資金。 */
    public BigDecimal equity;
    /** 使用者設定的單筆風險，減半之前；gate 是 HALF 時帳本會自己減半。長期不看。 */
    public double risk;
    /** 想要的盈虧比；長期不看。 */
    public Double rewardRisk;
    /** 訊號的收盤價，檢查追價用；null 就不檢查。 */
    public BigDecimal signalClose;
    /** 沒有訊號請填 NO_OPEN；null 當成無法判斷。長期不看。 */
    public Gate.Decision gate;
    /** 分配結果；沒有就留 null，額度帳本仍會自己檢查。 */
    public Allocator.Outcome allocation;
    /** 算出來的數量（Sizing.Result.qty）；沒有算就留 null，仍會用風險%檢查。 */
    public BigDecimal computedQty;
    /** 現在的現價，用來算長期現貨占用多少資金；沒有的幣用買進價。 */
    public java.util.Map<String, Double> prices = java.util.Map.of();
    public String note;
    /** 長期才能設：照規則，還是自己長抱。 */
    public tw.tradegate.core.Keep keep = tw.tradegate.core.Keep.RULE;
}
