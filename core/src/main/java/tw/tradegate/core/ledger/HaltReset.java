package tw.tradegate.core.ledger;

import tw.tradegate.rules.Strategy;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * 使用者看過停手原因後，明確按下「重新開始計算」的紀錄。
 *
 * 記的是「哪些單已經算過了」，不是只記時間：這樣補登舊的出場、改手機時鐘、匯入別的檔案，
 * 都不會讓一筆沒看過的虧損悄悄不算。
 */
public final class HaltReset {
    public final Strategy strategy;
    public final long at;
    /** 當時的回撤（取到小數 8 位）與連虧。 */
    public final double drawdown;
    public final int lossStreak;
    /** 這次確認涵蓋的已出場單。 */
    public final List<String> tradeIds;

    HaltReset(Strategy strategy, long at, double drawdown, int lossStreak, List<String> tradeIds) {
        this.strategy = strategy;
        this.at = at;
        this.drawdown = drawdown;
        this.lossStreak = lossStreak;
        this.tradeIds = Collections.unmodifiableList(new ArrayList<>(tradeIds));
    }

    private List<Object> all() {
        return Arrays.asList(strategy, at, drawdown, lossStreak, tradeIds);
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof HaltReset && ((HaltReset) o).all().equals(all());
    }

    @Override
    public int hashCode() {
        return all().hashCode();
    }
}
