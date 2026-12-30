package tw.tradegate.core.watch;

import org.json.JSONArray;
import org.json.JSONException;

import tw.tradegate.core.Kv;
import tw.tradegate.rules.CoinRules;
import tw.tradegate.rules.RuleConfig;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 觀察清單。順序就是訊號太多時的優先順序。
 *
 * 每次都重新讀儲存的內容，不留在記憶體：小工具和 App 各自開一份也不會互相蓋掉。
 */
public final class Watchlist {
    private static final Object LOCK = new Object();
    private static final String KEY = "watchlist", BROKEN = "watchlist.broken";
    /** 幣安的代號有中文和數字開頭的，但不會有小寫、空白或符號。 */
    private static final Pattern SYMBOL = Pattern.compile("[\\p{Lu}\\p{Lo}\\p{Nd}]{1,30}USDT");

    public enum Change {
        OK,
        /** 已經在清單裡。 */
        DUPLICATE,
        /** 已滿 20 個。 */
        FULL,
        /** 沒有通過新增前檢查（含離線，沒辦法檢查）。 */
        NOT_CHECKED,
        /** 還有沒結束的模擬單，不能刪。 */
        HELD,
        NOT_IN_LIST
    }

    /** 刪掉的幣和它原本的位置，拿來復原。 */
    public static final class Removed {
        public final Change change;
        public final String symbol;
        final int index;

        Removed(Change change, String symbol, int index) {
            this.change = change;
            this.symbol = symbol;
            this.index = index;
        }
    }

    /** 匯入的結果。 */
    public static final class Imported {
        /** false 表示格式不對，清單沒有動。 */
        public final boolean ok;
        /** 沒有匯入的項目：代號不對、不能加入、或超過 20 個。 */
        public final List<String> rejected;
        /** 匯入檔裡沒有，但還有未結束的模擬單，所以留在最後面。 */
        public final List<String> keptHeld;

        Imported(boolean ok, List<String> rejected, List<String> keptHeld) {
            this.ok = ok;
            this.rejected = rejected;
            this.keptHeld = keptHeld;
        }
    }

    private static final class Loaded {
        final List<String> symbols;
        final boolean broken;

        Loaded(List<String> symbols, boolean broken) {
            this.symbols = symbols;
            this.broken = broken;
        }
    }

    private final Kv kv;

    public Watchlist(Kv kv) {
        this.kv = kv;
    }

    /** 照優先順序。 */
    public List<String> symbols() {
        synchronized (LOCK) {
            return Collections.unmodifiableList(load().symbols);
        }
    }

    /**
     * 存的清單壞掉了：能讀懂的項目照用，都讀不懂就暫時用預設清單；原文留在備份裡。
     * 畫面要說出來，直到使用者改動清單或按了 acknowledge()。
     */
    public boolean broken() {
        synchronized (LOCK) {
            return load().broken;
        }
    }

    /** 使用者知道了，接受目前顯示的清單。備份不會刪。 */
    public void acknowledge() {
        synchronized (LOCK) {
            Loaded l = load();
            if (l.broken) save(l.symbols);
        }
    }

    /** 最近一次壞掉的原文；沒有是 null。 */
    public String brokenText() {
        synchronized (LOCK) {
            String last = null;
            for (int i = 1; kv.get(backupKey(i)) != null; i++) last = kv.get(backupKey(i));
            return last;
        }
    }

    // ---- 改動 ----

    /** 只接受檢查過的結果，所以沒檢查過的（例如離線）加不進來。 */
    public Change add(AddCheck.Verdict checked) {
        if (!checked.addable()) return Change.NOT_CHECKED;
        return insert(checked.symbol, Integer.MAX_VALUE);
    }

    /** @param held 有未結束模擬單的代號 */
    public Removed remove(String symbol, Collection<String> held) {
        synchronized (LOCK) {
            List<String> list = load().symbols;
            int i = list.indexOf(symbol);
            if (i < 0) return new Removed(Change.NOT_IN_LIST, symbol, -1);
            if (held.contains(symbol)) return new Removed(Change.HELD, symbol, -1);
            list.remove(i);
            save(list);
            return new Removed(Change.OK, symbol, i);
        }
    }

    /** 放回原本的位置；這段期間又加滿了就放不回去。 */
    public Change undo(Removed r) {
        return r.change == Change.OK ? insert(r.symbol, r.index) : r.change;
    }

    private Change insert(String symbol, int index) {
        synchronized (LOCK) {
            List<String> list = load().symbols;
            if (list.contains(symbol)) return Change.DUPLICATE;
            if (list.size() >= CoinRules.MAX_COINS) return Change.FULL;
            list.add(Math.min(index, list.size()), symbol);
            save(list);
            return Change.OK;
        }
    }

    public Change moveUp(String symbol) {
        return move(symbol, -1, false);
    }

    public Change moveDown(String symbol) {
        return move(symbol, 1, false);
    }

    /** @param index 移動後的位置，超出範圍就放到頭或尾 */
    public Change moveTo(String symbol, int index) {
        return move(symbol, index, true);
    }

    private Change move(String symbol, int n, boolean absolute) {
        synchronized (LOCK) {
            List<String> list = load().symbols;
            int from = list.indexOf(symbol);
            if (from < 0) return Change.NOT_IN_LIST;
            int to = Math.max(0, Math.min(list.size() - 1, absolute ? n : from + n));
            if (to == from) return Change.OK;
            list.remove(from);
            list.add(to, symbol);
            save(list);
            return Change.OK;
        }
    }

    // ---- 匯出與匯入 ----

    /** 給帳本一起匯出的片段。 */
    public JSONArray exportJson() {
        synchronized (LOCK) {
            return array(load().symbols);
        }
    }

    /**
     * 用匯入的清單取代現在的。不重複、最多 20 個；有未結束模擬單的幣一定留著。
     * 匯入的代號沒有上網檢查，更新時查不到就會顯示原因，不會產生訊號。
     */
    public Imported importJson(JSONArray fragment, Collection<String> held) {
        if (fragment == null) return new Imported(false, new ArrayList<>(), new ArrayList<>());
        List<String> rejected = new ArrayList<>(), kept = new ArrayList<>();
        Set<String> wanted = new LinkedHashSet<>();
        for (int i = 0; i < fragment.length(); i++) {
            Object v = fragment.opt(i);
            if (allowed(v)) wanted.add((String) v);
            else rejected.add(String.valueOf(v));
        }
        // 有東西卻沒有一個能用，就是拿錯檔案，不能把清單清空
        if (wanted.isEmpty() && fragment.length() > 0) return new Imported(false, rejected, kept);
        synchronized (LOCK) {
            for (String s : load().symbols) if (held.contains(s) && !wanted.contains(s)) kept.add(s);
            int heldLeft = kept.size();
            for (String s : wanted) if (held.contains(s)) heldLeft++;
            List<String> list = new ArrayList<>();
            for (String s : wanted) {
                // 留位置給後面有模擬單的幣
                if (held.contains(s)) heldLeft--;
                else if (list.size() + heldLeft >= CoinRules.MAX_COINS) {
                    rejected.add(s);
                    continue;
                }
                list.add(s);
            }
            list.addAll(kept);
            save(list);
        }
        return new Imported(true, rejected, kept);
    }

    private static boolean allowed(Object v) {
        if (!valid(v)) return false;
        String base = base((String) v);
        return !CoinRules.STABLE.contains(base) && !CoinRules.STOCKS.contains(base);
    }

    private static boolean valid(Object v) {
        return v instanceof String && SYMBOL.matcher((String) v).matches();
    }

    static String base(String symbol) {
        return symbol.substring(0, symbol.length() - 4);
    }

    // ---- 儲存 ----

    /** 呼叫的人要拿著鎖。回傳的 symbols 可以改。 */
    private Loaded load() {
        String text = kv.get(KEY);
        if (text == null) return new Loaded(new ArrayList<>(RuleConfig.TESTED), false);
        Set<String> out = new LinkedHashSet<>();
        boolean broken = false;
        try {
            JSONArray a = new JSONArray(text);
            for (int i = 0; i < a.length(); i++) {
                Object v = a.opt(i);
                if (!valid(v) || out.size() >= CoinRules.MAX_COINS || !out.add((String) v)) broken = true;
            }
        } catch (JSONException e) {
            broken = true;
        }
        if (!broken) return new Loaded(new ArrayList<>(out), false);
        backup(text);
        return new Loaded(new ArrayList<>(out.isEmpty() ? RuleConfig.TESTED : out), true);
    }

    /** 每一份壞掉的原文都留著，同一份只留一次。 */
    private void backup(String text) {
        int i = 1;
        for (String old; (old = kv.get(backupKey(i))) != null; i++) if (old.equals(text)) return;
        kv.put(backupKey(i), text);
    }

    private static String backupKey(int i) {
        return i == 1 ? BROKEN : BROKEN + "." + i;
    }

    private void save(List<String> symbols) {
        kv.put(KEY, array(symbols).toString());
    }

    private static JSONArray array(List<String> symbols) {
        JSONArray a = new JSONArray();
        for (String s : symbols) a.put(s);
        return a;
    }
}
