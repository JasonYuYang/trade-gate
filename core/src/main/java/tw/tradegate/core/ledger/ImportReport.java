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
        COIN_ALREADY_OPEN,
        /** 本身是新的，但和有衝突的單是同一批；只收一半，顆數和賺賠會重複算。 */
        RELATED
    }

    public static final class Conflict {
        public final String id, symbol;
        public final Why why;

        Conflict(String id, String symbol, Why why) {
            this.id = id;
            this.symbol = symbol;
            this.why = why;
        }
    }

    /** 新增的、和手機上完全一樣所以略過的。 */
    public final int added, same;
    public final List<Conflict> conflicts;
    /** 檔案裡的觀察清單片段，原封不動；沒有就是 null。帳本不解讀它。 */
    public final String watchlist;

    /** 匯入後，避險空單會超過現貨的幣（匯入前沒有的）。 */
    public final List<String> uncovered;
    /** 匯入後，同一種避險合約會有兩筆的幣（匯入前沒有的）。 */
    public final List<String> doubled;

    ImportReport(int added, int same, List<Conflict> conflicts, List<String> uncovered, List<String> doubled, String watchlist) {
        this.doubled = Collections.unmodifiableList(new ArrayList<>(doubled));
        this.uncovered = Collections.unmodifiableList(new ArrayList<>(uncovered));
        this.added = added;
        this.same = same;
        this.conflicts = Collections.unmodifiableList(new ArrayList<>(conflicts));
        this.watchlist = watchlist;
    }
}
