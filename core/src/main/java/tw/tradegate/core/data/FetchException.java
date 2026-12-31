package tw.tradegate.core.data;

/** 這一項讀不到。只影響這一項，不能當成 0，也不能用別的數字代替。 */
public final class FetchException extends Exception {
    public final ErrorKind kind;
    /** HTTP 狀態碼；沒有回應時是 0。 */
    public final int code;

    public FetchException(ErrorKind kind, int code) {
        super(kind + (code == 0 ? "" : " " + code));
        this.kind = kind;
        this.code = code;
    }

    static FetchException malformed() {
        return new FetchException(ErrorKind.MALFORMED, 200);
    }
}
