package tw.tradegate.rules;

/** 一根 K 棒。時間是 UTC 毫秒。 */
public final class Bar {
    public final long openTime;
    public final double open, high, low, close;
    /** 幣安給的收盤時間：這根的最後一毫秒。 */
    public final long closeTime;

    public Bar(long openTime, double open, double high, double low, double close, long closeTime) {
        this.openTime = openTime;
        this.open = open;
        this.high = high;
        this.low = low;
        this.close = close;
        this.closeTime = closeTime;
    }
}
