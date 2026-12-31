package tw.tradegate.core.data;

/** 讀不到資料的原因。畫面依這個決定要說什麼。 */
public enum ErrorKind {
    /** 連不上（沒網路、逾時）。 */
    OFFLINE,
    /** 451／403：這個地區或網路不能用這個端點。 */
    REGION_BLOCKED,
    /** 429／418：請求太多，要停一陣子。 */
    RATE_LIMITED,
    /** 幣安說沒有這個交易對。 */
    NOT_FOUND,
    /** 其他不是 200 的回應。 */
    SERVER,
    /** 有回應，但內容不完整或不是預期的格式。 */
    MALFORMED
}
