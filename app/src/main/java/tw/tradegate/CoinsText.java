package tw.tradegate;

import tw.tradegate.core.board.Words;
import tw.tradegate.core.data.CoinData;
import tw.tradegate.core.data.ErrorKind;
import tw.tradegate.core.watch.AddCheck;
import tw.tradegate.core.watch.CoinSearch;
import tw.tradegate.core.watch.Watchlist;
import tw.tradegate.rules.CoinRules;

import java.util.ArrayList;
import java.util.List;

/** 幣種管理頁的文字和狀態判斷。不碰畫面。 */
final class CoinsText {
    private CoinsText() {}

    static final int MAX_HITS = 20;
    /** 候選名單放多久算舊。 */
    static final long CANDIDATES_MS = 24 * 3_600_000L;
    static final String ORDER = "順序就是優先順序。同一天訊號太多時，額度先給排在前面的幣，不會去比哪個強。"
            + "按住左邊的 ☰ 拖曳，或用上移、下移。";
    static final String LIMIT = "最多 " + CoinRules.MAX_COINS + " 個。每個幣都要分別下載資料，太多會更新很慢，也可能被幣安限制讀取。";
    static final String BROKEN = "存在手機裡的觀察清單壞了一部分。下面是還能讀懂的；都讀不懂時，先用預設的 8 個幣。"
            + "請檢查有沒有少。原本的內容有留備份。";

    /** 搜尋要顯示的東西：一句說明，和要不要給「重試」。 */
    record Search(String message, boolean warning, boolean retry) {}

    /**
     * @param loading    正在讀候選名單
     * @param error      最近一次讀名單失敗的原因；沒有是 null
     * @param candidates 手上的名單有幾個（可能是舊的）
     */
    static Search search(String typed, boolean loading, ErrorKind error, int candidates, int hits) {
        String q = typed.trim();
        String old = error == null ? "" : "讀不到新名單（" + Words.error(error) + "），先用上次的。";
        if (candidates == 0) {
            if (error != null) {
                return new Search("還沒有可以搜尋的名單：" + Words.error(error) + "。要連上網路才能新增。", true, true);
            }
            if (loading) return new Search("正在讀幣安的交易對名單…", false, false);
        }
        if (q.isEmpty()) return new Search(old + "輸入代號或名稱，例如 sol。", error != null, error != null);
        if (hits == 0) {
            return new Search(old + "找不到「" + q + "」。只找得到幣安現貨正在交易的 USDT 交易對。", true, error != null);
        }
        if (hits > MAX_HITS) {
            return new Search(old + "找到 " + hits + " 個，先列 " + MAX_HITS + " 個。多打幾個字可以縮小範圍。", error != null, error != null);
        }
        return new Search(old + "找到 " + hits + " 個。", error != null, error != null);
    }

    /** 名單太舊、沒有，或時鐘被往回調過，就要重讀。 */
    static boolean candidatesDue(int count, long savedAt, long now) {
        return count == 0 || now < savedAt || now - savedAt >= CANDIDATES_MS;
    }

    /** 不能按「加入」的原因；可以是 null。 */
    static String cannotAdd(CoinSearch.Status s) {
        switch (s) {
            case IN_LIST: return "已在清單裡";
            case STABLECOIN: return "穩定幣或法幣，不能加入";
            case STOCK: return "代幣化股票或 ETF，不能加入";
            default: return null;
        }
    }

    /** 檢查結果，一條一句；第一句是結論。 */
    static List<String> verdict(AddCheck.Verdict v) {
        List<String> out = new ArrayList<>();
        String base = Words.base(v.symbol);
        switch (v.kind) {
            case OK:
                out.add(v.warnings.isEmpty() ? base + " 可以加入。" : base + " 可以加入，但先看這幾點：");
                for (AddCheck.Warning w : v.warnings) out.add(warning(w));
                break;
            case NOT_FOUND:
                out.add("不能加入：幣安現貨沒有正在交易的 " + base + "／USDT。");
                break;
            case NOT_TRADING:
                out.add("不能加入：幣安目前沒有開放交易 " + base + "（狀態 " + v.status + "）。");
                break;
            case STABLECOIN:
                out.add("不能加入：" + base + " 是穩定幣或法幣，或最近 90 天價格幾乎不動，用這套規則沒有意義。");
                break;
            case LEVERAGED:
                out.add("不能加入：" + base + " 是槓桿代幣，價格會自己耗損，這套規則不適用。");
                break;
            case STOCK:
                out.add("不能加入：" + base + " 是代幣化股票或 ETF。這套規則只給加密貨幣用。");
                break;
            case DUPLICATE:
                out.add(base + " 已在清單裡。");
                break;
            case LIST_FULL:
                out.add("不能加入：清單已滿。" + LIMIT + "先刪掉一個再加。");
                break;
            default:
                out.add("現在不能檢查：" + Words.error(v.error) + "。沒檢查過不能加入，請稍後再試。");
        }
        return out;
    }

    private static String warning(AddCheck.Warning w) {
        switch (w.kind) {
            case SHORT_HISTORY:
                return "資料不足，還差 " + (int) w.number + " 天才滿 200 根日線。加入後先不會有訊號。";
            case LOW_VOLUME:
                return "成交額偏低：最近 30 天的中位數是每天 " + Words.usdt(Math.round(w.number)) + " USDT，低於 "
                        + Words.usdt(CoinRules.LOW_VOLUME_USDT) + "。買賣價差可能比估算的大，實際成本會更高。";
            case UNTESTED:
                return Words.UNTESTED + "。只會看中期做多，用現貨。";
            default:
                return "它的價格跟著 " + w.text + " 走，不是獨立的幣。";
        }
    }

    /** 清單改動的結果。 */
    static String changed(Watchlist.Change c, String symbol) {
        String base = Words.base(symbol);
        switch (c) {
            case OK: return "好了。";
            case DUPLICATE: return base + " 已在清單裡。";
            case FULL: return "清單已滿，放不下 " + base + "。" + LIMIT;
            case NOT_CHECKED: return base + " 沒有通過檢查，不能加入。";
            case HELD: return base + " 還有沒結束的模擬單，不能刪除。先到帳本結束它。";
            default: return base + " 不在清單裡。";
        }
    }

    static String added(String symbol, int position) {
        return "已加入 " + Words.base(symbol) + "，排在第 " + position + "。正在下載資料。";
    }

    static String removed(String symbol) {
        return "已刪除 " + Words.base(symbol) + "。以前的模擬單紀錄都還在。";
    }

    /** 下架、暫停交易或還沒讀到時的原因；正常是 null。 */
    static String trouble(CoinData c, CoinData.Block block, int daysMissing) {
        String why = Words.block(block, c);
        if (block == CoinData.Block.NOT_LISTED) return why + "。不會再有訊號，可以自己刪除。";
        if (block == CoinData.Block.NOT_TRADING) return why + "（狀態 " + c.status.value + "）。不會有訊號。";
        if (why != null) return why;
        return daysMissing > 0 ? "資料不足，還差 " + daysMissing + " 天" : null;
    }
}
