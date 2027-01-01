package tw.tradegate;

import tw.tradegate.core.board.Board;
import tw.tradegate.core.board.Plan;
import tw.tradegate.core.board.Words;
import tw.tradegate.core.data.CoinData;
import tw.tradegate.core.data.Part;
import tw.tradegate.rules.Allocator;
import tw.tradegate.rules.Direction;
import tw.tradegate.rules.LongTerm;
import tw.tradegate.rules.Market;
import tw.tradegate.rules.MidTerm;
import tw.tradegate.rules.RuleConfig;
import tw.tradegate.rules.ShortTerm;
import tw.tradegate.rules.Sizing;
import tw.tradegate.rules.Strategy;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

/** 判斷頁要顯示哪些字和數字。不碰畫面。算不出來的一律說原因，不填假數字。 */
final class JudgeText {
    private JudgeText() {}

    static final String STOP_REMINDER = "開單後，馬上在交易所掛好止損單。這個 App 不會幫你下單，通知也不保證準時。";
    static final String REALITY = "盈虧比的現實檢查（中期，2022 至 2026 年底，BTC＋ETH 共 114 筆，浮盈曾走到的比例）："
            + "1 倍 47%、2 倍 33%、3 倍 23%、5 倍 10%。";
    static final String MISSING = "未取得";

    /** 左邊名稱、右邊數字。 */
    record Line(String name, String value) {}

    /** 一筆的下單數字。none 不是 null 時沒有數字，內容是原因。 */
    record Order(List<Line> lines, List<String> notes, String none) {
        static Order none(String why, Line... lines) {
            return new Order(List.of(lines), List.of(), why);
        }
    }

    /**
     * @param risk 使用者填的風險，減半之前的
     */
    static Order order(Board.Row r, Plan p, Double equity, double risk, double rewardRisk, long now, ZoneId zone) {
        switch (p.signal.kind) {
            case SIGNAL: break;
            case NO_DATA: return Order.none("資料不足，沒有訊號，所以沒有下單數字。");
            case NOT_APPLICABLE: return Order.none("這個幣不做" + Words.strategy(p.strategy) + "。");
            case MISSED: return Order.none("訊號已經過了，不追，所以沒有下單數字。");
            default: return Order.none("今天沒有可以做的訊號，所以沒有下單數字。");
        }
        if (p.verdict == Plan.Verdict.UNKNOWN) {
            return Order.none(p.priceMissing
                    ? (p.signal.market == Market.FUTURES ? "合約價格" : "價格") + "未取得，不能算數量。"
                    : "有必要的資料未取得，還不能判斷，所以不算數量。");
        }
        if (p.slot == null) return Order.none("結論是不開，所以不算數量。原因寫在上面。");
        Sizing.Result z = p.slot.size;
        switch (p.slot.outcome) {
            case OPEN: break;
            case INSUFFICIENT_FUNDS:
                return Order.none("資金不足，跳過", new Line("這筆需要的總資金（估算）", Words.usdt(z.requiredCapital) + " USDT"));
            case QUOTA_FULL: return Order.none("風險額度已滿，這筆不開。額度照觀察清單的順序分配。");
            case STOP_PASSED: return Order.none("現價已越過止損，這個訊號不能用了。");
            default:
                return Order.none(r.hedge != null && r.hedge.uncovered().signum() > 0 ? "避險空單比現貨多，先處理完再看這個幣的訊號。"
                        : "同一個幣不開第二筆。");
        }
        if (equity == null) return Order.none("還沒填總資金，所以不算數量。");
        if (z == null) return Order.none("交易所的下單限制未取得，不能算數量。");

        Allocator.Candidate c = p.slot.candidate;
        boolean futures = c.market == Market.FUTURES;
        String base = Words.base(r.symbol());
        Part<Double> price = futures ? r.coin.futuresPrice : r.coin.price;
        List<Line> out = new ArrayList<>();
        out.add(new Line("市場", futures ? "USDⓈ-M 永續，逐倉" : "現貨"));
        out.add(new Line("方向", Words.direction(c.direction)));
        out.add(new Line("現價（" + Words.time(price.fetchedAt, now, zone) + " 讀取）", Words.price(c.entry)));
        out.add(new Line("數量", z.qty.stripTrailingZeros().toPlainString() + " " + base));
        out.add(new Line("名目（這筆的總金額）", Words.usdt(z.notional) + " USDT"));
        out.add(new Line("止損價", Words.price(c.stop)));
        out.add(new Line("止損距離（從現價算）", Words.percent(z.stopDist)));
        out.add(new Line("碰到止損約虧（估算，含成本）", Words.usdt(z.lossAtStop) + " USDT"));
        out.add(new Line("目標價（盈虧比 " + NumberInput.show(rewardRisk) + "，未扣成本）", target(c, rewardRisk)));
        if (futures) {
            out.add(new Line("槓桿（估算）", z.leverage + " 倍"));
            out.add(new Line("逐倉保證金（估算）", Words.usdt(z.margin) + " USDT"));
            out.add(new Line("強平價（估算）", Double.isNaN(z.liquidation) ? "算不出來" : Words.price(z.liquidation)));
        }
        List<String> notes = new ArrayList<>();
        if (p.risk < risk) {
            notes.add("減半：這筆風險用 " + Words.percent(p.risk) + "，不是 " + Words.percent(risk) + "。");
        }
        String reduced = reduced(p, equity);
        if (reduced != null) notes.add(reduced);
        return new Order(out, notes, null);
    }

    private static String target(Allocator.Candidate c, double rewardRisk) {
        double move = Math.abs(c.entry - c.stop) * rewardRisk;
        double t = c.direction == Direction.LONG ? c.entry + move : c.entry - move;
        return t > 0 ? Words.price(t) : "走不到（會低於 0）";
    }

    /** 比「照風險算」少超過一個數量級距，就是被上限或現金縮小了；沒有是 null。 */
    private static String reduced(Plan p, double equity) {
        Allocator.Candidate c = p.slot.candidate;
        Sizing.Result z = p.slot.size;
        double want = equity * c.risk / (z.stopDist + c.market.cost());
        double step = c.filters.stepSize.doubleValue() * c.entry * (1 + 1e-9);
        if (want - z.notional <= step) return null;
        double cap = equity * RuleConfig.SINGLE_NOTIONAL_CAP;
        String why = cap - z.notional <= step ? "單筆最多只能用總資金的 0.5 倍"
                : c.market == Market.SPOT ? "可用現金不夠（已扣掉持倉和排在前面的訊號）"
                : "可用現金或合約總額度不夠（已扣掉持倉和排在前面的訊號）";
        return "數量已縮小：照風險可以到 " + Words.usdt(want) + " USDT，但" + why + "。";
    }

    // ---- 指標 ----

    static List<Line> indicators(Board.Row r, long now) {
        List<Line> out = new ArrayList<>();
        CoinData d = r.coin;
        MidTerm.Reading m = r.check.midReading;
        boolean ok = m != null && m.state != MidTerm.State.INSUFFICIENT_DATA;
        // 有讀到但天數不夠，和沒讀到是兩回事
        String none = m == null ? MISSING : "天數不夠";
        out.add(new Line("日線收盤", ok ? Words.price(m.close) : none));
        out.add(new Line("200 日均線", ok ? Words.price(m.sma200) : none));
        out.add(new Line("20 日最高收盤", ok ? Words.price(m.high20) : none));
        out.add(new Line("20 日最低收盤", ok ? Words.price(m.low20) : none));
        out.add(new Line("中期止損（最高和最低的中間）", ok ? Words.price(m.stop) : none));
        out.add(new Line("止損距離 d（從收盤價算）", ok ? Words.percent(m.stopDist) : none));
        out.add(new Line("30 日年化波動", r.check.vol30 == null ? MISSING : Words.percent(r.check.vol30)));
        boolean major = Market.isMajor(r.symbol());
        out.add(new Line("7 日平均資金費率（每 8 小時）", major ? funding(d.funding7d(now)) : "不適用，只用現貨"));
        ShortTerm.Reading s = r.check.shortReading;
        if (s != null && s.state != ShortTerm.State.INSUFFICIENT_DATA) {
            out.add(new Line("4 小時收盤", Words.price(s.close)));
            out.add(new Line("前 55 根 4 小時最高", Words.price(s.high55)));
            out.add(new Line("前 55 根 4 小時最低", Words.price(s.low55)));
            out.add(new Line("短期止損", Words.price(s.stop)));
            out.add(new Line("短期止損距離", Words.percent(s.stopDist)));
        }
        out.add(new Line("現貨現價", d.price.value == null ? MISSING : Words.price(d.price.value)));
        if (major) out.add(new Line("合約現價", d.futuresPrice.value == null ? MISSING : Words.price(d.futuresPrice.value)));
        return out;
    }

    /** 小數四位：0.0100% 是門檻，只寫兩位會把 0.0096% 說成剛好到。 */
    static String funding(Double v) {
        if (v == null) return MISSING;
        return new BigDecimal(v * 100).setScale(4, RoundingMode.HALF_UP).toPlainString() + "%";
    }

    /** 每一項資料是什麼時候的；最近一次讀取失敗也要說。 */
    static List<Line> times(Board.Row r, long now, ZoneId zone) {
        List<Line> out = new ArrayList<>();
        CoinData d = r.coin;
        out.add(new Line("判斷用的日線收在", r.check.dailyCloseAt == 0 ? MISSING : Words.time(r.check.dailyCloseAt, now, zone)));
        out.add(new Line("日線讀取", read(d.daily, now, zone)));
        out.add(new Line("現貨價讀取", read(d.price, now, zone)));
        if (Market.isMajor(r.symbol())) {
            out.add(new Line("4 小時線讀取", read(d.h4, now, zone)));
            out.add(new Line("合約價讀取", read(d.futuresPrice, now, zone)));
            out.add(new Line("資金費率讀取", read(d.funding, now, zone)));
        }
        return out;
    }

    private static String read(Part<?> p, long now, ZoneId zone) {
        String at = p.value == null ? MISSING : Words.time(p.fetchedAt, now, zone);
        return p.error == null ? at : at + "（最近一次失敗：" + Words.error(p.error) + "）";
    }

    // ---- 長期 ----

    static String longVerdict(Board.Row r) {
        LongTerm.Reading l = r.check.longTerm;
        if (l == null || l.target == null) return "資料不足";
        if (r.onlyOwn() && r.longAdvice != LongTerm.Advice.ADJUST) return "自己長抱";
        if (r.longAdvice == null) return "規則目標是總資金的 " + Words.percent(l.target);
        switch (r.longAdvice) {
            case SELL_ALL: return "賣出";
            case ADJUST: return r.longShare < l.target ? "低於目標，可調整" : "高於目標，可調整";
            default: return l.target == 0 ? "不持有" : "不用調整";
        }
    }

    static List<String> longReasons(Board.Row r, Double equity) {
        List<String> out = new ArrayList<>();
        LongTerm.Reading l = r.check.longTerm;
        if (l == null || l.target == null) {
            out.add("日線資料不夠或未取得，算不出目標占比");
            return out;
        }
        StringBuilder lines = new StringBuilder();
        for (int i = 0; i < l.on.length; i++) {
            lines.append(i == 0 ? "" : "、").append(RuleConfig.LONG_LINES[i]).append(" 日").append(l.on[i] ? "持有" : "空手");
        }
        out.add("用 4 種天數的突破各看一次，" + l.onCount + " 種說持有：" + lines);
        out.add("所以目標是總資金的 " + Words.percent(l.target) + (equity == null ? "" : "，約 " + Words.usdt(l.target * equity) + " USDT"));
        String sell = Words.longTermSell(l);
        if (r.onlyOwn()) out.add(r.offRule() ? "手上的長期都標成自己長抱，所以不提醒買，也不提醒賣；上面只是規則的看法。想知道什麼時候可以買，到帳本按「修改」，選「可以買時提醒」"
                : "手上的長期都標成自己長抱，不提醒賣；低於目標時會說可以買");
        else if (sell != null) out.add(sell + (r.mixed() ? "。自己長抱的不用" : ""));
        if (equity == null) out.add("還沒填總資金，不能和實際占比比較");
        else if (r.longShare == null) out.add("現貨價格未取得，不能和實際占比比較");
        else {
            out.add("帳本裡的長期持倉占 " + Words.percent(r.longShare)
                    + (r.mixed() ? "，其中自己長抱 " + Words.percent(r.ownShare) : ""));
            if (r.longAdvice == LongTerm.Advice.ADJUST) out.add("和目標差超過 20%（相對值）才提示調整");
            if (r.longAdvice == LongTerm.Advice.SELL_ALL) out.add("目標是 0，但還有持倉" + (r.mixed() ? "。要賣的是照規則的那部分" : ""));
        }
        return out;
    }

    /** 這個幣有沒有要判斷某個策略。 */
    static boolean shown(String symbol, Strategy s) {
        return s == Strategy.MID || Market.isMajor(symbol);
    }
}
