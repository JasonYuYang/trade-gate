package tw.tradegate.core.ledger;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** 匯入的結果。有衝突的那幾筆保留手機上的，檔案裡的沒有匯入。 */
public final class ImportReport {
    public enum Why {
        /** 編號一樣但內容不同。 */
        DIFFERENT,
        /** 這個幣在手機上已經有另一筆未結束的單。 */
        COIN_ALREADY_OPEN
    }

    public static final class Conflict {
        public final String id, symbol;
        public final Why why;

        Conflict(Trade t, Why why) {
            this.id = t.id;
            this.symbol = t.symbol;
            this.why = why;
        }
    }

    /** 新增的、和手機上完全一樣所以略過的。 */
    public final int added, same;
    public final List<Conflict> conflicts;
    /** 檔案裡的觀察清單片段，原封不動；沒有就是 null。帳本不解讀它。 */
    public final String watchlist;

    ImportReport(int added, int same, List<Conflict> conflicts, String watchlist) {
        this.added = added;
        this.same = same;
        this.conflicts = Collections.unmodifiableList(new ArrayList<>(conflicts));
        this.watchlist = watchlist;
    }
}
