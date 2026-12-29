package tw.tradegate.rules;

/**
 * 所有規則數字都在這一個檔，並標版本。
 *
 * 沒有使用者同意，不能為了讓績效好看而改這裡的參數。改了任何一個數字就要改 VERSION。
 */
public final class RuleConfig {
    public static final String VERSION = "1.0.0";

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
    /** 倉位公式裡的成本（進出手續費與滑價），加在止損距離上。 */
    public static final double COST = 0.0016;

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
    /** 7 日平均資金費率（每 8 小時），做多。 */
    public static final double HALF_MID_FUNDING = 0.0003;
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
    /** 幣安的維持保證金分級表要金鑰才讀得到，所以固定用這個值並標「估算」。 */
    public static final double MAINT_MARGIN_ESTIMATE = 0.005;

    // ── 回撤線 ──
    public static final double MID_HALF_DD = 0.13, MID_STOP_DD = 0.22;
    public static final int MID_STOP_LOSSES = 11;
    public static final double SHORT_HALF_DD = 0.10, SHORT_STOP_DD = 0.20;
    public static final int SHORT_STOP_LOSSES = 13;
    public static final double LONG_HALF_DD = 0.17, LONG_STOP_DD = 0.33;
    /** 中期回撤線以每筆風險 1% 為準；平均風險較低時按比例縮小，最低為一半。 */
    public static final double MID_DD_BASE_RISK = 0.01;
    public static final double MID_DD_MIN_SCALE = 0.5;
}
