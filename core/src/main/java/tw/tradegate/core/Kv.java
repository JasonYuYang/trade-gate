package tw.tradegate.core;

/** 存字串的地方；手機上是 SharedPreferences 或檔案，測試時是記憶體。 */
public interface Kv {
    /** 沒有就回 null。 */
    String get(String key);

    /** value 為 null 表示刪除。寫入失敗要丟例外，不能默默吞掉。 */
    void put(String key, String value);
}
