package tw.tradegate.core.ledger;

import tw.tradegate.core.board.Words;
import tw.tradegate.rules.Direction;
import tw.tradegate.rules.DrawdownLines;
import tw.tradegate.rules.Market;
import tw.tradegate.rules.RuleConfig;
import tw.tradegate.rules.Strategy;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** 帳本頁的文字。只轉換，不判斷。 */
public final class LedgerWords {
    private LedgerWords() {}

    public static final String PUT_ON_EXCHANGE = "如果你真的下了單，止損一定要掛在交易所。這個 App 不會幫你下單，通知也不保證準時。";
    public static final String R_MEANING = "「賺賠幾倍風險」：1 倍＝這筆碰到最初止損會虧的錢（含成本）。賺 2 倍就是賺回兩次那筆錢。";

    public static String violation(Violation.Kind k) {
        switch (k) {
            case GATE_NO_OPEN: return "守門說不開，或沒有當天的訊號";
            case GATE_UNKNOWN: return "守門無法判斷就開了";
            case STOP_PASSED: return "現價已越過訊號的止損";
            case RISK_ABOVE_CAP: return "單筆風險超過上限";
            case TOTAL_RISK_ABOVE_CAP: return "持倉風險合計超過 " + Words.percent(RuleConfig.TOTAL_RISK_CAP);
            case QUOTA_FULL: return "額度已滿，插隊開倉";
            case SIZE_ABOVE_COMPUTED: return "部位比算出來的大";
            case TOTAL_NOTIONAL_ABOVE_CAP: return "合約名目合計超過總資金";
            case INSUFFICIENT_FUNDS: return "資金不足";
            case REWARD_RISK_LOW: return "盈虧比低於 2";
            case REWARD_RISK_HIGH: return "盈虧比高於 5";
            case HEDGE_UNCOVERED: return "避險空單已經比現貨多，還加空";
            case CHASE: return "離訊號價太遠，追價";
            case STOP_WIDENED: return "止損往不利的方向移";
            default: return "該移止損時沒有移";
        }
    }

    /** 存檔之前先說；沒有違規是 null。 */
    public static String warning(List<Violation> all) {
        if (all.isEmpty()) return null;
        StringBuilder b = new StringBuilder("這筆會記成違規：");
        for (int i = 0; i < all.size(); i++) b.append(i == 0 ? "" : "、").append(violation(all.get(i).kind));
        return b.toString();
    }

    public static String error(LedgerException.Code c) {
        switch (c) {
            case MISSING_FIELD: return "還有欄位沒填";
            case BAD_NUMBER: return "有數字不合理，請再檢查一次";
            case BAD_TIME: return "時間不對：不能在未來，也不能早於進場或上一次移止損";
            case STOP_WRONG_SIDE: return "止損放錯邊：做多要低於進場價，做空要高於進場價";
            case CLOSE_TOO_LOW: return "「漲到多少就收掉」要比進場價高";
            case STOP_NOT_APPLICABLE: return "長期持有不設止損";
            case STOP_UNCHANGED: return "新的止損和現在一樣，不用再記";
            case MARKET_NOT_ALLOWED: return "這個組合不做：只有 BTC、ETH 可以做空、短期和長期";
            case ALREADY_OPEN: return "這個幣已有未結束的單，不能再開第二筆";
            case NOT_FOUND: return "找不到這筆單";
            case ALREADY_CLOSED: return "這筆已經出場了";
            case HEDGE_MARGIN: return "保證金太少，照這個數字一開就會被強平";
            case BAD_SIZE: return "數量不對：不能比手上的多，幣本位要填整數張";
            case NOT_HALTED: return "目前沒有停手，不用重新開始";
            case BAD_FILE: return "這個檔案不是帳本，或內容不完整。手機上的帳本沒有動";
            default: return "帳本是新版 App 存的，請先更新 App。資料沒有動";
        }
    }

    /** 匯入時，同一個代碼要說檔案的事。 */
    public static String importError(LedgerException.Code c) {
        if (c == LedgerException.Code.BAD_TIME) return "檔案裡有未來的時間，沒有匯入。請檢查兩支手機的時鐘";
        if (c == LedgerException.Code.NEWER_VERSION) return "檔案或帳本是新版 App 存的，請先更新 App。資料沒有動";
        return error(LedgerException.Code.BAD_FILE);
    }

    public static String stopSide(Direction d) {
        return d == Direction.LONG ? "做多的止損要低於進場價" : "做空的止損要高於進場價";
    }

    /** 這一格哪裡不對；可以用是 null。 */
    public static String numberProblem(String text) {
        try {
            BigDecimal v = Amounts.parse(text);
            if (v == null) return "還沒填";
            Decimals.positive(v, "number");
            return null;
        } catch (NumberFormatException | LedgerException e) {
            return "請填大於 0 的數字，例如 1,234.5";
        }
    }

    public static String exitReason(Trade.ExitReason r) {
        switch (r) {
            case STOP_HIT: return "碰到止損";
            case STOP_PASSED: return "已越過止損，直接出場";
            case TARGET: return "到達目標";
            case REBALANCE: return "長期調整占比";
            case HEDGE_LOSS: return "付掉幣本位避險虧的幣";
            default: return "自己決定出場";
        }
    }

    public static String kind(Trade t) {
        return Words.strategy(t.strategy) + Words.direction(t.direction) + "・" + (t.market == Market.SPOT ? "現貨" : "合約") + (t.own ? "・自己長抱" : "");
    }

    // ---- 賺賠：顏色之外一定有 ▲▼ 或文字 ----

    /** 小到顯示不出來的也要說是賺還是賠。 */
    private static String signed(double v, String unit) {
        if (v == 0) return "打平";
        String way = v > 0 ? "▲ 賺" : "▼ 賠";
        BigDecimal a = BigDecimal.valueOf(Math.abs(v)).setScale(2, RoundingMode.HALF_UP);
        return a.signum() == 0 ? way + "不到 0.01" + unit : way + " " + Words.usdt(a.doubleValue()) + unit;
    }

    public static String money(BigDecimal v) {
        return signed(v.doubleValue(), " USDT");
    }

    public static String r(double v) {
        return signed(v, " 倍風險");
    }

    /** 一筆單以 price 出場的結果；長期沒有倍數。 */
    public static String result(Trade t, BigDecimal price) {
        Double r = t.rAt(price);
        return money(t.pnlAt(price)) + (r == null ? "" : "（" + r(r) + "）");
    }

    // ---- 停手線 ----

    /** 現在用哪一組門檻，寫出數字。 */
    public static String thresholds(Strategy s, boolean strict) {
        double half, stop;
        int losses = 0;
        String why = "";
        switch (s) {
            case MID:
                half = strict ? RuleConfig.MID_STRICT_HALF_DD : RuleConfig.MID_HALF_DD;
                stop = strict ? RuleConfig.MID_STRICT_STOP_DD : RuleConfig.MID_STOP_DD;
                losses = strict ? RuleConfig.MID_STRICT_STOP_LOSSES : RuleConfig.MID_STOP_LOSSES;
                why = strict ? "（較嚴的一組：清單只有 BTC、ETH，每筆風險不超過 0.5%）" : "（一般的一組）";
                break;
            case SHORT:
                half = RuleConfig.SHORT_HALF_DD;
                stop = RuleConfig.SHORT_STOP_DD;
                losses = RuleConfig.SHORT_STOP_LOSSES;
                break;
            default:
                half = RuleConfig.LONG_HALF_DD;
                stop = RuleConfig.LONG_STOP_DD;
        }
        return "回撤 " + Words.percent(half) + " 減半，" + Words.percent(stop)
                + (losses > 0 ? " 或連虧超過 " + losses + " 筆停手" : " 停手") + why;
    }

    public static String level(Stats s) {
        if (s.level == DrawdownLines.Level.STOP) return "已到停手線";
        if (s.level == DrawdownLines.Level.HALF) {
            return s.strategy == Strategy.LONG_TERM ? "已到減半線" : "已到減半線，新的單風險減半";
        }
        return "正常";
    }

    /** 停手時的說明。 */
    public static String halted(Stats s, long now, ZoneId zone) {
        String name = Words.strategy(s.strategy);
        return name + "在 " + when(s.haltedAt, now, zone) + " 那筆出場後到了停手線。"
                + (s.strategy == Strategy.LONG_TERM ? "先不要再買進，" : "現在" + name + "的訊號都會顯示不開。")
                + "先停下來，看看是照規則虧的，還是有違規。之後賺回來也不會自動解除。";
    }

    public static final String RESTART = "重新開始後，回撤和連虧從之後出場的單重新算起。舊的單、成績和最大回撤都會留著。";

    // ---- 時間 ----

    /** 今年的不寫年份。 */
    public static String when(long at, long now, ZoneId zone) {
        ZonedDateTime t = Instant.ofEpochMilli(at).atZone(zone);
        boolean sameYear = t.getYear() == Instant.ofEpochMilli(now).atZone(zone).getYear();
        return (sameYear ? "" : t.getYear() + "/")
                + String.format(Locale.ROOT, "%d/%d %02d:%02d", t.getMonthValue(), t.getDayOfMonth(), t.getHour(), t.getMinute());
    }

    // ---- 匯入 ----

    public static List<String> report(ImportReport r, boolean done) {
        List<String> out = new ArrayList<>();
        out.add((done ? "已加入 " : "會加入 ") + r.added + " 筆，" + r.same + " 筆和手機上一樣，略過。");
        if (!r.conflicts.isEmpty()) out.add("有 " + r.conflicts.size() + " 筆衝突，保留手機上的，檔案裡的不匯入：");
        for (ImportReport.Conflict c : r.conflicts) {
            out.add("・" + Words.base(c.symbol) + "：" + (c.why == ImportReport.Why.DIFFERENT ? "同一筆單，內容不同"
                    : c.why == ImportReport.Why.RELATED ? "和手機上的單是同一批（同一筆分出來的，或避險賺賠的幣），收進來會重複算"
                    : "手機上已有這個幣未結束的單"));
        }
        for (String s : r.uncovered) {
            out.add("注意：匯入後，" + Words.base(s) + " 的避險空單會比長期現貨多。多出來的部分不是避險");
        }
        for (String s : r.doubled) {
            out.add("注意：匯入後，" + Words.base(s) + " 同一種避險空單會有兩筆，可能是同一筆重複了。匯入後請到帳本處理");
        }
        return out;
    }
}
