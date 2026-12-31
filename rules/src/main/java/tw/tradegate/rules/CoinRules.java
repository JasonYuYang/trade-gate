package tw.tradegate.rules;

import java.util.Map;
import java.util.Set;

/** 哪些幣不能加入觀察清單、哪些要警告。名單是 2026-12-30 從幣安現貨資料整理的，見 docs/decisions.md D5、D6。 */
public final class CoinRules {
    private CoinRules() {}

    public static final int MAX_COINS = 20;
    /** 最近 30 根已收盤日線的 USDT 成交額中位數低於這個就警告，由使用者決定。 */
    public static final double LOW_VOLUME_USDT = 1_000_000;
    public static final int VOLUME_DAYS = 30;
    /** 幣安目前用來標示代幣化股票／ETF 的權限群組。沒有寫在官方文件裡，所以另外留 STOCKS 名單。 */
    public static final String STOCK_PERMISSION = "TRD_GRP_261";

    /** 穩定幣與法幣。 */
    public static final Set<String> STABLE = Set.of("USDC", "FDUSD", "TUSD", "USDE", "USD1", "USDS", "RLUSD",
            "XUSD", "U", "BFUSD", "RWUSD", "EUR", "EURI", "KGST", "DAI", "USDP", "PYUSD", "AEUR", "BUSD");
    /** 名單外的穩定幣：最近 90 個收盤價都在中位數的上下 2% 以內。 */
    public static final int STABLE_DAYS = 90;
    public static final double STABLE_BAND = 0.02;

    /** 追蹤另一個資產的幣：可以加，但要提醒。值是它追蹤的東西。 */
    public static final Map<String, String> TRACKS = Map.of("WBTC", "BTC", "WBETH", "ETH", "BNSOL", "SOL",
            "PAXG", "黃金", "XAUT", "黃金");

    /** 代幣化股票與 ETF（含 TQQQB、SQQQB 這類槓桿產品）。這套規則只給加密貨幣用，不能加入。 */
    public static final Set<String> STOCKS = Set.of(
            "AAOIB", "AAPLB", "ADBEB", "AGPUB", "ALABB", "AMATB", "AMCB", "AMDB", "AMZNB", "ANTB", "APPB",
            "ARMB", "ARTYB", "ASMLB", "ASTSB", "AVGOB", "AXTIB", "BABAB", "BBB", "BEB", "BMNRB", "BNCB",
            "BOTB", "BRKBB", "BSPB", "BYDB", "CBRSB", "COHRB", "COINB", "COSTB", "CRCLB", "CRDOB", "CRMB",
            "CRWDB", "CRWVB", "CYPHB", "DELLB", "DJTB", "DRAMB", "EWJB", "EWTB", "EWYB", "EWZB", "EWZSB",
            "FLNCB", "FRHCB", "FWDIB", "GEVB", "GIGADEVB", "GLWB", "GMEB", "GOOGLB", "GPROB", "GSB", "HIMSB",
            "HOODB", "HPEB", "IBITB", "IBMB", "IGVB", "INTCB", "INTWB", "IRENB", "IWMB", "JPMB", "KORUB",
            "KSTRB", "KUAISHOUB", "LITEB", "LLYB", "MDBB", "MEITUANB", "MELIB", "METAB", "MINIMAXB", "MRNAB",
            "MRVLB", "MSFTB", "MSTRB", "MUB", "MUUB", "MVLLB", "NBISB", "NFLXB", "NOKB", "NUB", "NVDAB",
            "NVDLB", "ORCLB", "PDDB", "PENGB", "PLTRB", "POPMARTB", "PYPLB", "QCOMB", "QNTB", "QQQB", "RDDTB",
            "RKLBB", "SECZB", "SHAZB", "SKDDB", "SKHYB", "SKUUB", "SMCIB", "SMHB", "SNDKB", "SNXXB", "SOXLB",
            "SOXSB", "SOXXB", "SPCXB", "SPYB", "SQQQB", "STXB", "TENCENTB", "TMFB", "TQQQB", "TSLAB", "TSMB",
            "TTWOB", "USARB", "USDEB", "UVXYB", "VSTB", "WDCB", "WENB", "XIAOMIB", "ZHIPUB", "ZHONGJIB", "ZMB");

    /**
     * 最近的收盤價幾乎不動，是穩定幣。
     *
     * @param closes 已收盤的收盤價；不足 STABLE_DAYS 根時不判斷
     */
    public static boolean looksStable(double[] closes) {
        if (closes.length < STABLE_DAYS) return false;
        double[] last = java.util.Arrays.copyOfRange(closes, closes.length - STABLE_DAYS, closes.length);
        double mid = median(last);
        for (double c : last) if (Math.abs(c / mid - 1) > STABLE_BAND + 1e-12) return false;
        return true;
    }

    public static double median(double[] values) {
        double[] v = values.clone();
        java.util.Arrays.sort(v);
        int n = v.length;
        return n % 2 == 1 ? v[n / 2] : (v[n / 2 - 1] + v[n / 2]) / 2;
    }
}
