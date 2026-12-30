package tw.tradegate.core.watch;

import tw.tradegate.rules.CoinRules;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 在候選名單裡找幣。打的字只拿來比對，不會進網址。 */
public final class CoinSearch {
    private CoinSearch() {}

    public enum Status {
        /** 可以送去檢查（AddCheck），還不保證能加。 */
        AVAILABLE,
        IN_LIST,
        /** 穩定幣或法幣，不能加。 */
        STABLECOIN,
        /** 代幣化股票或 ETF，不能加。 */
        STOCK
    }

    public static final class Hit {
        public final String symbol, base;
        public final Status status;

        Hit(String symbol, String base, Status status) {
            this.symbol = symbol;
            this.base = base;
            this.status = status;
        }
    }

    /** 官方資料沒有全名，只有預設 8 個幣另外認名稱（SUI 沒有通用的中文名）；都要先轉成大寫。 */
    private static final Map<String, List<String>> NAMES = Map.of(
            "BTC", List.of("BITCOIN", "比特幣", "比特币"),
            "ETH", List.of("ETHEREUM", "以太幣", "以太币", "以太坊", "乙太幣", "乙太坊"),
            "SOL", List.of("SOLANA", "索拉納", "索拉纳"),
            "BNB", List.of("BINANCE COIN", "幣安幣", "币安币"),
            "SUI", List.of("SUI NETWORK"),
            "XRP", List.of("RIPPLE", "瑞波幣", "瑞波币"),
            "DOGE", List.of("DOGECOIN", "狗狗幣", "狗狗币"),
            "AVAX", List.of("AVALANCHE", "雪崩幣", "雪崩币", "雪崩協議", "雪崩协议"));

    /**
     * 完全相同的排最前面，再來是開頭相同，最後是中間有的；同一級短的在前。
     *
     * @param candidates 幣安正在交易的 USDT 交易對（CoinStore.candidates()）
     */
    public static List<Hit> search(String typed, Collection<String> candidates, Collection<String> watchlist) {
        List<List<String>> ranked = List.of(new ArrayList<>(), new ArrayList<>(), new ArrayList<>());
        String q = normalize(typed);
        List<Hit> out = new ArrayList<>();
        if (q.isEmpty()) return out;
        for (String symbol : candidates) {
            int rank = rank(Watchlist.base(symbol), q);
            if (rank >= 0) ranked.get(rank).add(symbol);
        }
        for (List<String> group : ranked) {
            group.sort((a, b) -> a.length() != b.length() ? a.length() - b.length() : a.compareTo(b));
            for (String symbol : group) {
                String base = Watchlist.base(symbol);
                out.add(new Hit(symbol, base, status(symbol, base, watchlist)));
            }
        }
        return out;
    }

    private static Status status(String symbol, String base, Collection<String> watchlist) {
        if (watchlist.contains(symbol)) return Status.IN_LIST;
        if (CoinRules.STABLE.contains(base)) return Status.STABLECOIN;
        if (CoinRules.STOCKS.contains(base)) return Status.STOCK;
        return Status.AVAILABLE;
    }

    /** 全形轉半形、去掉空白、轉大寫；打整個交易對（SOLUSDT、sol/usdt）也可以。 */
    static String normalize(String typed) {
        if (typed == null) return "";
        String q = Normalizer.normalize(typed, Normalizer.Form.NFKC).trim().toUpperCase(Locale.ROOT);
        if (q.length() > 4 && q.endsWith("USDT")) {
            q = q.substring(0, q.length() - 4);
            while (!q.isEmpty() && "/-_ ".indexOf(q.charAt(q.length() - 1)) >= 0) q = q.substring(0, q.length() - 1);
        }
        return q;
    }

    /** 0 完全相同、1 開頭相同、2 中間有、-1 不符。名稱只比開頭，免得打兩個字母就冒出不相干的幣。 */
    private static int rank(String base, String q) {
        int best = base.equals(q) ? 0 : base.startsWith(q) ? 1 : base.contains(q) ? 2 : -1;
        for (String name : NAMES.getOrDefault(base, List.of())) {
            if (name.equals(q)) return 0;
            if (name.startsWith(q) && best != 0) best = 1;
        }
        return best;
    }
}
