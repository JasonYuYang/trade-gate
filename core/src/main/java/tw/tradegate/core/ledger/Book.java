package tw.tradegate.core.ledger;

import java.util.ArrayList;
import java.util.List;

/** 帳本的全部內容，存檔和匯出共用。 */
final class Book {
    final List<Trade> trades = new ArrayList<>();
    final List<HaltReset> resets = new ArrayList<>();
    /** 壞掉的舊存檔放在哪些 key；只存在手機，不匯出。 */
    final List<String> backups = new ArrayList<>();
    /** 只有匯出檔才有。 */
    String watchlist;

    int indexOf(String id) {
        for (int i = 0; i < trades.size(); i++) if (trades.get(i).id.equals(id)) return i;
        return -1;
    }

    /**
     * 這筆未結束的單會不會和帳本裡的撞幣。規格：同一個幣已有持倉時，不再開第二筆。
     * 唯一的例外是長期加長期：長期靠分批買進調整占比，每次買進各記一筆。
     */
    boolean coinTaken(Trade t) {
        if (!t.isOpen()) return false;
        for (Trade o : trades) {
            if (o.isOpen() && o.symbol.equals(t.symbol) && !(o.initialStop() == null && t.initialStop() == null)) return true;
        }
        return false;
    }
}
