package tw.tradegate.core.ledger;

import tw.tradegate.core.Keep;
import tw.tradegate.rules.Direction;
import tw.tradegate.rules.Strategy;

import java.util.ArrayList;
import java.util.List;

/** 帳本的全部內容，存檔和匯出共用。 */
final class Book {
    final List<Trade> trades = new ArrayList<>();
    final List<Hedge> hedges = new ArrayList<>();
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
     * 幣本位避險賺到的幣（t.hedge 不是 null）不是使用者開的單，什麼時候都收。
     * 例外：長期加長期（靠分批買進調整占比，每次各記一筆），和長期現貨加照訊號做空（docs/hedge.md）。
     */
    boolean coinTaken(Trade t) {
        if (!t.isOpen()) return false;
        for (Trade o : trades) {
            if (o.isOpen() && o.symbol.equals(t.symbol) && !together(o, t)) return true;
        }
        return false;
    }

    private static boolean together(Trade a, Trade b) {
        boolean x = a.strategy == Strategy.LONG_TERM, y = b.strategy == Strategy.LONG_TERM;
        return x && y || x && a.hedge != null || y && b.hedge != null || x && b.direction == Direction.SHORT || y && a.direction == Direction.SHORT;
    }

    /** 只懂版本 1 的 App 會把這份當成壞掉、換成空的；寫成版本 2，它才會說「請更新」。 */
    boolean needsVersion2() {
        if (!hedges.isEmpty()) return true;
        for (Trade t : trades) if (t.from != null) return true; // 分批賣的：舊的 App 匯入時會把賣掉的那塊當成新的一筆，同樣的幣算兩次
        for (Trade t : trades) if (t.own) return true; // 舊的 App 不認得，會叫人賣掉，存檔時還會把標記弄丟
        for (Trade t : trades) for (Violation v : t.violations) if (v.kind == Violation.Kind.HEDGE_UNCOVERED) return true;
        for (Trade a : trades) {
            if (!a.isOpen() || a.strategy != Strategy.LONG_TERM) continue;
            for (Trade b : trades) {
                if (b.isOpen() && b.strategy != Strategy.LONG_TERM && b.symbol.equals(a.symbol)) return true;
            }
        }
        return false;
    }

    /** 新到手的幣要怎麼抱：還沒賣掉的長期現貨全部都是自己長抱，就跟著；不然照規則。 */
    Keep keep(String symbol) {
        Keep all = Keep.RULE;
        for (Trade t : trades) {
            if (!t.isOpen() || t.strategy != Strategy.LONG_TERM || !t.symbol.equals(symbol)) continue;
            if (!t.own) return Keep.RULE;
            if (all != Keep.OWN_BUY) all = t.keep;
        }
        return all;
    }

    int hedgeIndex(String id) {
        for (int i = 0; i < hedges.size(); i++) if (hedges.get(i).id.equals(id)) return i;
        return -1;
    }

    Exposure exposure(String symbol) {
        return new Exposure(symbol, trades, hedges);
    }
}
