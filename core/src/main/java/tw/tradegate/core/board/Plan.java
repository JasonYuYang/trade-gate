package tw.tradegate.core.board;

import tw.tradegate.rules.Allocator;
import tw.tradegate.rules.CoinCheck;
import tw.tradegate.rules.Limits;
import tw.tradegate.rules.Strategy;

import java.util.List;

/** 一個幣、一個策略（中期或短期）今天的結論和理由。 */
public final class Plan {
    /** 給使用者看的結論；順序就是「哪個比較值得先看」。 */
    public enum Verdict { OPEN, HALF, UNKNOWN, NO_OPEN, NO_DATA, NOT_APPLICABLE }

    public final Strategy strategy;
    public final CoinCheck.Signal signal;
    public final Verdict verdict;
    /** 單筆限制擋下的原因。 */
    public final List<Limits.Block> blocks;
    /** 有訊號、需要現價，但沒有這根收盤之後的價格（合約常見）：倉位和「不追」都無法判斷。 */
    public final boolean priceMissing;
    /** 帳本讀不到：不知道有沒有持倉、額度剩多少、有沒有停手。 */
    public final boolean ledgerMissing;
    /** 用來算的現價；沒有是 null。 */
    public final Double price;
    /** 減半後的風險%。 */
    public final double risk;
    /** 分配額度的結果；沒走到分配是 null。 */
    public final Allocator.Slot slot;

    Plan(Strategy strategy, CoinCheck.Signal signal, Verdict verdict, List<Limits.Block> blocks,
         boolean priceMissing, boolean ledgerMissing, Double price, double risk, Allocator.Slot slot) {
        this.strategy = strategy;
        this.signal = signal;
        this.verdict = verdict;
        this.blocks = blocks;
        this.priceMissing = priceMissing;
        this.ledgerMissing = ledgerMissing;
        this.price = price;
        this.risk = risk;
        this.slot = slot;
    }

    public boolean canOpen() {
        return verdict == Verdict.OPEN || verdict == Verdict.HALF;
    }
}
