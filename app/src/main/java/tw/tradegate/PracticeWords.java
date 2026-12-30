package tw.tradegate;

import tw.tradegate.core.board.Words;
import tw.tradegate.core.practice.Candle;
import tw.tradegate.core.practice.Category;
import tw.tradegate.core.practice.Choice;
import tw.tradegate.core.practice.Reason;
import tw.tradegate.core.practice.Reveal;
import tw.tradegate.core.practice.Score;
import tw.tradegate.core.practice.Step;
import tw.tradegate.core.practice.Verdict;
import tw.tradegate.rules.Market;
import tw.tradegate.rules.MidTermReplay.Exit;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.DoubleFunction;

/** 練習頁的文字。只轉換，不判斷；揭曉之前用到的都是換算過的價格和相對天數。 */
final class PracticeWords {
    private PracticeWords() {}

    // ---- 數字 ----

    static String tick(double v) {
        return new BigDecimal(v).round(new MathContext(6, RoundingMode.HALF_UP)).stripTrailingZeros().toPlainString();
    }

    /** v 的寫法；和 other 不同卻會寫成一樣時，多寫幾位，才看得出誰高誰低。 */
    static String apart(double v, double other, DoubleFunction<String> plain, double times, String unit) {
        String s = plain.apply(v);
        if (v == other || Double.isNaN(v) || Double.isNaN(other) || !s.equals(plain.apply(other))) return s;
        for (int digits = 6; digits <= 17; digits++) {
            MathContext c = new MathContext(digits, RoundingMode.HALF_UP);
            BigDecimal a = new BigDecimal(v * times).round(c), b = new BigDecimal(other * times).round(c);
            if (a.compareTo(b) != 0) return a.stripTrailingZeros().toPlainString() + unit;
        }
        return s;
    }

    private static String price(double v, double other) {
        return apart(v, other, Words::price, 1, "");
    }

    private static String percent(double v, double other) {
        return apart(v, other, Words::percent, 100, "%");
    }

    /** 日線以 UTC 切分，所以寫 UTC 的日期。 */
    static String date(long openTime) {
        LocalDate d = Instant.ofEpochMilli(openTime).atZone(ZoneOffset.UTC).toLocalDate();
        return d.getYear() + "/" + d.getMonthValue() + "/" + d.getDayOfMonth();
    }

    static String day(int d) {
        return d < 0 ? -d + " 天前" : d == 0 ? "出題日" : "第 " + d + " 天";
    }

    /** 賺賠幾倍風險。 */
    static String result(double r) {
        String n = String.format(Locale.ROOT, "%.2f", Math.abs(r));
        return n.equals("0.00") ? "不賺不賠" : (r > 0 ? "賺 " : "賠 ") + n + " 倍風險";
    }

    // ---- 題目 ----

    static String category(Category c) {
        return c == Category.MAJOR ? "主流幣" : "山寨幣";
    }

    static String categoryRule(Category c) {
        return c == Category.MAJOR ? "主流幣：可以做多，也可以做空。" : "山寨幣：只能做多，不做空。";
    }

    static String choice(Choice c) {
        return c == Choice.LONG ? "做多" : c == Choice.SHORT ? "做空" : "不開";
    }

    /** 作答要看的四個數字：名稱、數字。 */
    static String[][] numbers(Candle c) {
        List<String[]> out = new ArrayList<>();
        out.add(new String[] {"收盤", Words.price(c.close)});
        out.add(new String[] {"200 日均線", Double.isNaN(c.sma200) ? "資料不足" : beside(c.sma200, c.close)});
        out.add(new String[] {"20 日最高收盤", beside(c.high20, c.close)});
        out.add(new String[] {"20 日最低收盤", beside(c.low20, c.close)});
        return out.toArray(new String[0][]);
    }

    /** 和收盤寫起來一樣、其實不同時，多寫幾位並註明高低。 */
    private static String beside(double v, double close) {
        if (v == close || !Words.price(v).equals(Words.price(close))) return Words.price(v);
        return price(v, close) + (v > close ? "（比收盤高一點）" : "（比收盤低一點）");
    }

    /** 不看圖也能作答的說明。 */
    static String chart(List<Candle> question, Verdict v, List<Step> steps) {
        Candle c = steps.isEmpty() ? question.get(question.size() - 1) : steps.get(steps.size() - 1).candle;
        StringBuilder s = new StringBuilder("日 K 線圖，目前到").append(day(c.day)).append("。");
        for (String[] n : numbers(c)) s.append(n[0]).append(" ").append(n[1]).append("。");
        if (v != null && !Double.isNaN(v.entry)) {
            s.append("進場 ").append(Words.price(v.entry)).append("。");
            if (steps.isEmpty()) {
                s.append("止損 ").append(Words.price(v.stop)).append("。");
            } else {
                Step last = steps.get(steps.size() - 1);
                s.append(last.exit == Exit.OPEN ? "止損 " + Words.price(last.stopAfter)
                        : "出場 " + Words.price(last.exitPrice)).append("。");
            }
        }
        return s.toString();
    }

    // ---- 作答之後 ----

    static String verdict(Verdict v) {
        return (v.matched ? "符合規則" : "不符合規則") + "：你選" + choice(v.choice) + "，規則是" + choice(v.rule);
    }

    static String reason(Reason r) {
        String v = price(r.value, r.limit), l = price(r.limit, r.value);
        switch (r.code) {
            case ABOVE_SMA: return "收盤 " + v + " 高於 200 日均線 " + l + "，只看做多。";
            case BELOW_SMA: return "收盤 " + v + " 低於 200 日均線 " + l + "，只看做空。";
            case AT_SMA: return "收盤 " + v + " 剛好等於 200 日均線 " + l + "，兩邊都不開。";
            case AT_20D_HIGH: return "收盤 " + v + " 到了 20 日最高收盤 " + l + "，是做多訊號。";
            case NOT_AT_20D_HIGH: return "收盤 " + v + " 還沒到 20 日最高收盤 " + l + "，沒有做多訊號。";
            case AT_20D_LOW: return "收盤 " + v + " 到了 20 日最低收盤 " + l + "，是做空訊號。";
            case NOT_AT_20D_LOW: return "收盤 " + v + " 還沒到 20 日最低收盤 " + l + "，沒有做空訊號。";
            case STOP_DISTANCE_OK:
                return "止損距離 " + percent(r.value, r.limit) + "，沒有低於下限 " + percent(r.limit, r.value) + "。";
            case STOP_TOO_CLOSE:
                return "止損距離 " + percent(r.value, r.limit) + "，低於下限 " + percent(r.limit, r.value) + "，不開。";
            case ALT_NOT_SHORTED: return "山寨幣不做空，所以不開。";
            default: throw new AssertionError(r.code);
        }
    }

    /** 接下來播的是哪一筆，以及使用者那筆為什麼不能播。 */
    static String play(Verdict v) {
        String why = v.play == Verdict.Play.STOP_WRONG_SIDE ? "你選" + choice(v.choice) + "，但止損會落在現價錯的一邊，掛不出去。"
                : v.play == Verdict.Play.STOP_TOO_CLOSE ? "你選" + choice(v.choice) + "，但止損離現價太近，不能播放。" : "";
        if (v.playing == Choice.NONE) return why + "這題沒有單可以播放。";
        String entry = "用收盤 " + Words.price(v.entry) + " 進場，止損 " + Words.price(v.stop) + "。";
        if (v.play != Verdict.Play.OK) return why + "接下來播放規則的" + choice(v.playing) + "：" + entry;
        return (v.matched ? "你和規則都" + choice(v.playing) : "規則不開，接下來播放你選的" + choice(v.playing)) + "：" + entry;
    }

    static String step(Step s) {
        StringBuilder t = new StringBuilder(day(s.candle.day)).append("：收盤 ").append(Words.price(s.candle.close)).append("。");
        String before = Words.price(s.stopBefore), after = Words.price(s.stopAfter), exit = Words.price(s.exitPrice);
        if (s.exit == Exit.STOP) {
            return t.append(s.gapped ? "開盤就越過止損 " + before + "，用開盤價 " + exit + " 出場。"
                    : "盤中碰到止損 " + before + "，出場。").toString();
        }
        if (s.exit == Exit.REVERSE_SIGNAL) return t.append("出現反方向的訊號，用收盤價 ").append(exit).append(" 出場。").toString();
        if (s.stopPassed) {
            return t.append("新的止損 ").append(after).append(" 已越過現價，掛不出去，要直接出場。練習會用下一天的價格計算。").toString();
        }
        return t.append(before.equals(after) ? "止損不動：" + after : "止損移到 " + after).append("。").toString();
    }

    // ---- 揭曉 ----

    /** 怎麼結束的；不寫價格，因為旁邊是真實價格，換算過的會混在一起。 */
    static String ended(Step s) {
        String how = s.exit == Exit.OPEN ? "資料播完了，還沒出場" : s.exit == Exit.REVERSE_SIGNAL ? "出現反方向的訊號，用收盤價出場"
                : s.gapped ? "開盤就越過止損，用開盤價出場" : "盤中碰到止損，出場";
        return day(s.candle.day) + "：" + how + "。";
    }

    static String coin(Reveal r) {
        return Words.base(r.symbol) + "（" + (Market.isMajor(r.symbol) ? "主流幣" : "山寨幣") + "）";
    }

    static String yours(Reveal r, Verdict v) {
        if (r.yours != null) return outcome(r.yours);
        return v.play == Verdict.Play.NOT_OPENED ? "沒有開單，不賺不賠" : "這筆掛不出止損，不計算";
    }

    static String rules(Reveal r) {
        return r.rules == null ? "沒有開單，不賺不賠" : outcome(r.rules);
    }

    private static String outcome(Reveal.Trade t) {
        return Words.direction(t.direction) + "，" + result(t.netR) + (t.exit == Exit.OPEN ? "（估算）" : "");
    }

    /** 真實的進出場；名稱、數字。 */
    static String[][] trade(Reveal.Trade t) {
        boolean open = t.exit == Exit.OPEN;
        return new String[][] {
                {"進場", Words.price(t.entry)},
                {"一開始的止損", Words.price(t.initialStop)},
                {open ? "最後收盤" : "出場", Words.price(t.exitPrice)},
                {open ? "最後一天" : "出場日", date(t.exitTime)},
                {"已扣來回成本", Words.percent(t.cost)},
        };
    }

    static final String ESTIMATE = "資料播完時還沒出場，結果是用最後收盤價估算的，不是真的出場。";
    static final String R_MEANING = "1 倍風險＝進場到一開始止損的距離。已扣手續費和滑價，賠的時候可能超過 1 倍。";

    // ---- 統計 ----

    static int answered(Score s) {
        return s.signalMatched() + s.signalMissed() + s.otherMatched() + s.otherMissed();
    }

    static String total(Score s) {
        return "已答 " + answered(s) + " 題，" + (s.signalMatched() + s.otherMatched()) + " 題符合規則";
    }

    static String count(int matched, int missed) {
        return "符合 " + matched + "\n不符合 " + missed;
    }

    static final String SCORE_MEANING = "這裡只算有沒有照規則，不算賺賠。符合規則不代表會賺錢。";
}
