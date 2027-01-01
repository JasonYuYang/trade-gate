package tw.tradegate.core.ledger;

import java.util.Objects;

/** 一次違規。模擬單的用處是誠實，所以違規照樣能記，但要留下紀錄。 */
public final class Violation {
    public enum Kind {
        /** 守門說不開（包含根本沒有訊號），還是開了。 */
        GATE_NO_OPEN,
        /** 守門無法判斷，還是開了。 */
        GATE_UNKNOWN,
        /** 訊號的止損已經被越過，還是開了。 */
        STOP_PASSED,
        /** 單筆風險超過策略上限。 */
        RISK_ABOVE_CAP,
        /** 中、短期風險合計超過 2%。 */
        TOTAL_RISK_ABOVE_CAP,
        /** 合計沒有超過 2%，但前面已經有訊號放不下，這筆是插隊。 */
        QUOTA_FULL,
        /** 部位比算出來的大，或單筆名目超過總資金 0.5 倍。 */
        SIZE_ABOVE_COMPUTED,
        /** 合約名目合計超過總資金 1 倍。 */
        TOTAL_NOTIONAL_ABOVE_CAP,
        /** 資金不足（低於最小下單量，或可用現金不夠）。 */
        INSUFFICIENT_FUNDS,
        REWARD_RISK_LOW, REWARD_RISK_HIGH,
        /** 避險空單已經比現貨多，還加空。 */
        HEDGE_UNCOVERED,
        /** 現價離訊號收盤太遠，追價。 */
        CHASE,
        /** 止損往不利的方向移。 */
        STOP_WIDENED,
        /** 該移止損的時候沒有移。 */
        STOP_NOT_MOVED
    }

    public final Kind kind;
    /** 發生的時間（UTC 毫秒）。 */
    public final long at;

    Violation(Kind kind, long at) {
        this.kind = kind;
        this.at = at;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof Violation && ((Violation) o).kind == kind && ((Violation) o).at == at;
    }

    @Override
    public int hashCode() {
        return Objects.hash(kind, at);
    }

    @Override
    public String toString() {
        return kind + "@" + at;
    }
}
