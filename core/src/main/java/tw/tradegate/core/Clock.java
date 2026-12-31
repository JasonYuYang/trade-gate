package tw.tradegate.core;

/** 時間來源；測試時換成假的。 */
public interface Clock {
    /** 牆上時間（UTC 毫秒）。 */
    long now();
}
