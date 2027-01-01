package tw.tradegate.core.ledger;

/** 帳本拒絕這個動作，什麼都沒有寫入。畫面照 code 決定要說什麼。 */
public final class LedgerException extends RuntimeException {
    public enum Code {
        /** 必填的欄位沒填。 */
        MISSING_FIELD,
        /** 價格、數量、總資金或風險不是合理的正數。 */
        BAD_NUMBER,
        /** 時間在未來、出場早於進場，或止損移動早於上一次；匯入時是檔案裡有未來的時間。 */
        BAD_TIME,
        /** 止損要在虧損的那一側。 */
        STOP_WRONG_SIDE,
        /** 長期持倉不用止損；其他策略一定要有。 */
        STOP_NOT_APPLICABLE,
        /** 新的止損和現在一樣。 */
        STOP_UNCHANGED,
        /** 這個策略、幣、方向不能做，或市場選錯（例如山寨幣做空、現貨做空）。 */
        MARKET_NOT_ALLOWED,
        /** 這個幣已經有持倉。 */
        ALREADY_OPEN,
        NOT_FOUND, ALREADY_CLOSED,
        /** 避險的保證金太少，一開就會被強平。 */
        HEDGE_MARGIN,
        /** 「漲到多少就收掉」沒有比進場價高。 */
        CLOSE_TOO_LOW,
        /** 平倉或賣出的數量比手上的多，或張數不是整數。 */
        BAD_SIZE,
        /** 沒有達到停手線，不能重設回撤起點。 */
        NOT_HALTED,
        /** 檔案不是帳本，或裡面有不合理的資料。 */
        BAD_FILE,
        /** 比這個版本的 App 新，要先更新 App。原本的資料沒有動。 */
        NEWER_VERSION
    }

    public final Code code;

    LedgerException(Code code, String detail) {
        super(code + ": " + detail);
        this.code = code;
    }
}
