package tw.tradegate.rules;

/**
 * 所有規則數字都在這一個檔，並標版本。
 *
 * 沒有使用者同意，不能為了讓績效好看而改這裡的參數。改了任何一個數字就要改 VERSION。
 */
public final class RuleConfig {
    public static final String VERSION = "2.0.0";

    private RuleConfig() {}

    // ── 時間 ──
    public static final long HOUR_MS = 3_600_000L;
    public static final long H4_MS = 4 * HOUR_MS;
    /** 日線以 UTC 00:00 切分（台北 08:00）。 */
    public static final long DAY_MS = 24 * HOUR_MS;

    // ── 共用 ──
    public static final int SMA_DAYS = 200;
    /** 年化波動＝日報酬樣本標準差 × √365。 */
    public static final int DAYS_PER_YEAR = 365;
    /** 倉位公式裡的來回成本（手續費＋滑價），加在止損距離上。合約：0.05% × 2 ＋ 滑價 0.06%。 */
    public static final double FUTURES_COST = 0.0016;
    /** 現貨一般用戶單邊手續費 0.1%；來回成本 0.1% × 2 ＋ 同樣的滑價 0.06%。個人費率要金鑰才查得到，所以是估算。 */
    public static final double SPOT_FEE = 0.001;
    public static final double SPOT_COST = 0.0026;

    // ── 市場選擇 ──
    /** 只有這些幣可以做空、做短期和長期；其他幣只能用現貨做多中期。 */
    public static final java.util.List<String> MAJORS = java.util.List.of("BTCUSDT", "ETHUSDT");
    /** 測過中期規則的幣，也是預設觀察清單（順序就是優先順序）。 */
    public static final java.util.List<String> TESTED = java.util.List.of(
            "BTCUSDT", "ETHUSDT", "SOLUSDT", "BNBUSDT", "SUIUSDT", "XRPUSDT", "DOGEUSDT", "AVAXUSDT");

    // ── 中期（日線） ──
    public static final int MID_CHANNEL = 20;
    public static final double MID_MIN_STOP_DIST = 0.005;
    public static final double MID_RISK_CAP = 0.02;

    // ── 短期（4 小時） ──
    /** 突破前 55 根的最高價／最低價，不含訊號棒。 */
    public static final int SHORT_BREAKOUT = 55;
    /** 止損用最近 20 根（含訊號棒）的最高價與最低價。 */
    public static final int SHORT_STOP_BARS = 20;
    public static final double SHORT_MIN_STOP_DIST = 0.01;
    public static final double SHORT_RISK_CAP = 0.01;

    // ── 長期（現貨，只買） ──
    public static final int[] LONG_LINES = {20, 40, 60, 100};
    public static final double LONG_MAX_SHARE = 0.50;
    public static final double LONG_TARGET_VOL = 0.25;
    public static final int LONG_VOL_DAYS = 90;
    /** 實際占比偏離目標超過這個相對值才提示調整。 */
    public static final double LONG_REBALANCE_BAND = 0.20;

    // ── 減半條件 ──
    public static final int HALF_VOL_DAYS = 30;
    public static final double HALF_VOL = 0.72;
    public static final double HALF_MID_STOP_DIST = 0.10;
    /** 7 日平均資金費率（每 8 小時），短期做多。中期做多用現貨，不看資金費率。 */
    public static final double HALF_SHORT_FUNDING = 0.0001;
    /** 7 日平均＝最近 21 筆。 */
    public static final int FUNDING_COUNT = 21;
    public static final long EVENT_WINDOW_MS = 24 * HOUR_MS;
    /** 中這麼多項以上就不開；剛好少一項是減半。 */
    public static final int HALF_CONDITIONS_NO_OPEN = 2;

    // ── 帳戶限制 ──
    public static final double DEFAULT_RISK = 0.005;
    public static final double TOTAL_RISK_CAP = 0.02;
    public static final double TOTAL_NOTIONAL_CAP = 1.0;
    public static final double SINGLE_NOTIONAL_CAP = 0.5;
    public static final double MIN_REWARD_RISK = 2.0;
    public static final double MAX_REWARD_RISK = 5.0;
    /** 現價離訊號收盤超過「訊號收盤到止損距離」的這個比例就不追。 */
    public static final double CHASE_LIMIT = 0.25;

    // ── 倉位 ──
    public static final int MAX_LEVERAGE = 3;
    /** 顯示槓桿 = max(1, floor(min(3, 1 ÷ (2d + 1%))))。 */
    public static final double LEVERAGE_BUFFER = 0.01;
    /** 只有合約用。幣安的維持保證金分級表要金鑰才讀得到，所以固定用這個值並標「估算」。 */
    public static final double MAINT_MARGIN_ESTIMATE = 0.005;

    // ── 回撤線 ──
    /** 多幣、每筆 0.5% 用的門檻，不隨風險縮放。 */
    public static final double MID_HALF_DD = 0.13, MID_STOP_DD = 0.22;
    public static final int MID_STOP_LOSSES = 19;
    /** 觀察清單只有 BTC、ETH 且每筆風險不超過 0.5% 時，改用較嚴的門檻。 */
    public static final double MID_STRICT_HALF_DD = 0.065, MID_STRICT_STOP_DD = 0.11;
    public static final int MID_STRICT_STOP_LOSSES = 11;
    public static final double MID_STRICT_MAX_RISK = 0.005;
    public static final double SHORT_HALF_DD = 0.10, SHORT_STOP_DD = 0.20;
    public static final int SHORT_STOP_LOSSES = 13;
    public static final double LONG_HALF_DD = 0.17, LONG_STOP_DD = 0.33;
}
