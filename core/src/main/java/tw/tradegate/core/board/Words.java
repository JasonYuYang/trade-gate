package tw.tradegate.core.board;

import tw.tradegate.core.data.Calendar;
import tw.tradegate.core.data.CoinData;
import tw.tradegate.core.data.ErrorKind;
import tw.tradegate.core.data.Part;
import tw.tradegate.core.ledger.Exposure;
import tw.tradegate.core.ledger.Hedge;
import tw.tradegate.rules.Allocator;
import tw.tradegate.rules.CoinCheck;
import tw.tradegate.rules.Direction;
import tw.tradegate.rules.DrawdownLines;
import tw.tradegate.rules.Gate;
import tw.tradegate.rules.Limits;
import tw.tradegate.rules.LongTerm;
import tw.tradegate.rules.Market;
import tw.tradegate.rules.RuleConfig;
import tw.tradegate.rules.Strategy;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** 小工具和 App 共用的文字，兩邊才不會說出不同的話。只轉換，不判斷。 */
public final class Words {
    private Words() {}

    // ---- 數字與時間 ----

    /** 價格：至少 5 位有效數字，太大的取到整數。 */
    public static String price(double v) {
        if (Double.isNaN(v) || Double.isInfinite(v)) return "—";
        double a = Math.abs(v);
        int digits = a >= 10_000 ? 0 : a >= 1_000 ? 1 : a >= 100 ? 2 : -1;
        BigDecimal d = new BigDecimal(v);
        d = digits >= 0 ? d.setScale(digits, RoundingMode.HALF_UP) : d.round(new MathContext(5, RoundingMode.HALF_UP));
        return format("#,##0.############", d);
    }

    public static String usdt(double v) {
        return Double.isNaN(v) ? "—" : format("#,##0.##", new BigDecimal(v));
    }

    /** 0.005 → 0.5%。 */
    public static String percent(double v) {
        return Double.isNaN(v) ? "—" : format("#,##0.##", new BigDecimal(v * 100)) + "%";
    }

    private static String format(String pattern, BigDecimal v) {
        DecimalFormat f = new DecimalFormat(pattern, DecimalFormatSymbols.getInstance(Locale.ROOT));
        f.setRoundingMode(RoundingMode.HALF_UP);
        String s = f.format(v);
        return s.equals("-0") ? "0" : s;
    }

    /** 今天的只寫時間，不是今天的加上日期。 */
    public static String time(long at, long now, ZoneId zone) {
        ZonedDateTime t = Instant.ofEpochMilli(at).atZone(zone);
        String hm = String.format(Locale.ROOT, "%02d:%02d", t.getHour(), t.getMinute());
        return t.toLocalDate().equals(Instant.ofEpochMilli(now).atZone(zone).toLocalDate()) ? hm : date(at, zone) + " " + hm;
    }

    public static String date(long at, ZoneId zone) {
        ZonedDateTime t = Instant.ofEpochMilli(at).atZone(zone);
        return t.getMonthValue() + "/" + t.getDayOfMonth();
    }

    /** SOLUSDT → SOL。 */
    public static String base(String symbol) {
        return symbol.endsWith("USDT") ? symbol.substring(0, symbol.length() - 4) : symbol;
    }

    // ---- 狀態 ----

    /** 標題右邊那句：資料時間，或為什麼不是今天的。 */
    public static String status(Board b, Busy.State busy, ZoneId zone) {
        if (busy == Busy.State.BUSY) return "更新中…";
        if (b.freshness == Board.Freshness.EMPTY) return "還沒有資料，點 ↻ 重試";
        String t = time(b.dataAt, b.now, zone);
        if (busy == Busy.State.TIMED_OUT || b.lastRunFailed) return "更新失敗，顯示 " + t + " 的資料";
        return b.freshness == Board.Freshness.STALE ? "資料已舊：" + t : t + " 更新";
    }

    /** 狀態那句要不要用琥珀色。 */
    public static boolean statusIsWarning(Board b, Busy.State busy) {
        return busy == Busy.State.TIMED_OUT || (busy == Busy.State.IDLE && b.freshness != Board.Freshness.FRESH);
    }

    /** 可開 1・持倉 2・不開 5；讀不到的另外算，不混進「不開」。 */
    public static String counts(Board b) {
        StringBuilder s = new StringBuilder("可開 " + b.openCount() + "・持倉 " + (b.ledgerReadable ? String.valueOf(b.holdingCount) : "讀不到") + "・不開 "
                + (b.count(Plan.Verdict.NO_OPEN)));
        int unknown = b.count(Plan.Verdict.UNKNOWN), none = b.count(Plan.Verdict.NO_DATA);
        if (unknown > 0) s.append("・無法判斷 ").append(unknown);
        if (none > 0) s.append("・資料不足 ").append(none);
        return s.toString();
    }

    public static String openRisk(Board b) {
        if (!b.ledgerReadable) return "持倉風險讀不到";
        return "持倉風險 " + percent(b.openRisk) + "／" + percent(RuleConfig.TOTAL_RISK_CAP);
    }

    public static String event(Calendar.Type t) {
        switch (t) {
            case FOMC: return "聯準會利率";
            case CPI: return "CPI";
            default: return "非農";
        }
    }

    public static String nextEvent(Board b, ZoneId zone) {
        if (b.eventWithin24h == null || b.nextEvent == null) return "行事曆未取得";
        return "下個數據 " + date(b.nextEvent.at, zone) + " " + event(b.nextEvent.type);
    }

    // ---- 結論 ----

    public static String direction(Direction d) {
        return d == Direction.LONG ? "做多" : "做空";
    }

    public static String strategy(Strategy s) {
        return s == Strategy.MID ? "中期" : s == Strategy.SHORT ? "短期" : "長期";
    }

    public static String verdict(Plan p) {
        String way = p.signal.direction == Direction.SHORT ? "空" : "多";
        switch (p.verdict) {
            case OPEN: return "可開" + way;
            case HALF: return "減半開" + way;
            case NO_OPEN: return "不開";
            case UNKNOWN: return "無法判斷";
            case NO_DATA: return "資料不足";
            default: return "不適用";
        }
    }

    /** 小工具一行放得下的理由：最重要的那一條。 */
    public static String shortReason(Board.Row r, Plan p) {
        List<String> all = reasons(r, p);
        return all.isEmpty() ? "" : all.get(0);
    }

    /** 每一條理由，最重要的在前。 */
    public static List<String> reasons(Board.Row r, Plan p) {
        List<String> out = new ArrayList<>();
        CoinCheck.Signal s = p.signal;
        boolean mid = p.strategy == Strategy.MID;
        switch (s.kind) {
            case NO_DATA:
                out.add(noData(r, p));
                return out;
            case NOT_APPLICABLE:
                out.add("只有 BTC、ETH 做" + strategy(p.strategy));
                return out;
            case NO_SIGNAL:
                out.add(noSignal(r, mid));
                return out;
            case ALT_NO_SHORT:
                out.add("在 200 日均線下，山寨幣不做空");
                return out;
            case MISSED:
                out.add("訊號已過 1 根，不追");
                return out;
            default:
        }
        for (Gate.Reason g : s.gate.blocks) out.add(gate(g, p, r));
        for (Limits.Block b : p.blocks) out.add(limit(b, p));
        if (p.slot != null && p.slot.outcome != Allocator.Outcome.OPEN) out.add(slot(p, r));
        if (s.gate.decision == Gate.Decision.NO_OPEN && s.gate.blocks.isEmpty()) out.add("兩個以上減半條件，不開");
        if (p.ledgerMissing) out.add(LEDGER_UNREADABLE);
        if (p.priceMissing) out.add((s.market == Market.FUTURES ? "合約" : "") + "價格未取得，無法判斷");
        for (Gate.Reason g : s.gate.unknowns) out.add(gate(g, p, r));
        for (Gate.Reason g : s.gate.halvings) out.add(gate(g, p, r));
        out.add(signal(s.direction, mid));
        return out;
    }

    private static String signal(Direction d, boolean mid) {
        String line = mid ? " 20 日" : "前 55 根 4 小時";
        return d == Direction.LONG ? "突破" + line + "高點" : "跌破" + line + "低點";
    }

    private static String noSignal(Board.Row r, boolean mid) {
        if (r.check.midReading == null) return "沒有訊號";
        boolean above = r.check.midReading.close > r.check.midReading.sma200;
        if (!mid) return above ? "4 小時還沒突破高點" : "4 小時還沒跌破低點";
        if (above) return "還沒突破 20 日高點";
        return Market.isMajor(r.symbol()) ? "低於 200 日均線，還沒破低點" : "低於 200 日均線，不做多"; // 其他幣本來就不做空
    }

    /** App 裡用的完整說法；小工具放不下，用 reasons()。 */
    public static List<String> explain(Board.Row r, Plan p) {
        if (p.signal.kind != CoinCheck.Kind.NO_SIGNAL || r.check.midReading == null) return reasons(r, p);
        boolean above = r.check.midReading.close > r.check.midReading.sma200;
        if (p.strategy == Strategy.SHORT) {
            return List.of(above ? "日線在 200 日均線之上，只能做多；4 小時還沒突破前 55 根高點"
                    : "日線在 200 日均線之下，只能做空；4 小時還沒跌破前 55 根低點");
        }
        if (above) return List.of("價格在 200 日均線之上，但還沒突破 20 日高點");
        return List.of(Market.isMajor(r.symbol()) ? "價格在 200 日均線之下，不做多；還沒跌破 20 日低點，也不做空"
                : "價格在 200 日均線之下，不做多");
    }

    /** 今天的一句話結論。 */
    public static String today(Board b) {
        int stops = 0, open = 0, known = 0;
        for (Board.Row r : b.rows) {
            for (StopAdvice s : r.stops) {
                if (s.action != StopAdvice.Action.KEEP && s.action != StopAdvice.Action.NONE) stops++;
            }
            if (r.main().canOpen()) open++;
            if (r.main().verdict != Plan.Verdict.UNKNOWN && r.main().verdict != Plan.Verdict.NO_DATA) known++;
        }
        String news = open > 0 ? "有 " + open + " 個幣可以開單" : known == 0 ? "現在還不能判斷"
                : known < b.rows.size() ? "沒有可以開的單，有些幣還不能判斷" : "今天沒有可以開的單";
        return stops > 0 ? "先處理 " + stops + " 筆止損。" + news : news;
    }

    public static String openRiskFull(Board b) {
        if (!b.ledgerReadable) return openRisk(b);
        if (b.holdingCount == 0) {
            for (Board.Row r : b.rows) if (r.hedge != null) return "除了避險空單，沒有其他持倉";
            return "目前沒有持倉";
        }
        return "持倉用掉的風險額度 " + percent(b.openRisk) + "，上限 " + percent(RuleConfig.TOTAL_RISK_CAP);
    }

    public static String nextEventFull(Board b, ZoneId zone) {
        if (b.eventWithin24h == null || b.nextEvent == null) return nextEvent(b, zone);
        return date(b.nextEvent.at, zone) + " 公布美國" + event(b.nextEvent.type) + "，前 24 小時內開單風險減半";
    }

    private static String noData(Board.Row r, Plan p) {
        String block = block(r.block, r.coin);
        if (block != null) return block;
        CoinCheck.Signal s = p.signal;
        if (s.barsMissing > 0) return "還差 " + s.barsMissing + (p.strategy == Strategy.MID ? " 天" : " 根 4 小時線");
        Part<?> part = p.strategy == Strategy.MID || r.check.dailyCloseAt == 0 ? r.coin.daily : r.coin.h4;
        if (part.error != null) return error(part.error);
        switch (s.problem) {
            case DUPLICATE: return "價格資料重複";
            case GAP: return "價格資料中斷";
            default: return "還沒有最新的收盤資料";
        }
    }

    /** 幣本身的問題；沒問題是 null。 */
    public static String block(CoinData.Block b, CoinData c) {
        switch (b) {
            case NONE: return null;
            case NOT_LISTED: return "幣安已沒有這個交易對";
            case NOT_TRADING: return "幣安暫停交易或已下架";
            default: return c.status.error != null ? error(c.status.error)
                    : b == CoinData.Block.NEVER_LOADED ? "還沒讀取過" : "今天還沒更新";
        }
    }

    public static String error(ErrorKind e) {
        switch (e) {
            case OFFLINE: return "連不上幣安";
            case REGION_BLOCKED: return "這個網路所在地區不能讀";
            case RATE_LIMITED: return "讀取太頻繁，稍後再試";
            case NOT_FOUND: return "幣安找不到這個交易對";
            case SERVER: return "幣安伺服器暫時有問題";
            default: return "收到的資料格式不對";
        }
    }

    private static String gate(Gate.Reason g, Plan p, Board.Row r) {
        switch (g) {
            case STOP_TOO_CLOSE: return "止損太近（" + percent(p.signal.stopDist) + "）";
            case FUNDING_NEGATIVE_NO_SHORT: return "資金費率為負，不追空";
            case STOP_LINE: return strategy(p.strategy) + "已到停手線";
            case HIGH_VOL: return "波動偏高（年化 " + percent(r.check.vol30) + "）";
            case WIDE_STOP: return "止損較遠（" + percent(p.signal.stopDist) + "）";
            case FUNDING_HIGH: return "資金費率偏高";
            case EVENT_SOON: return "24 小時內有重要數據";
            case DRAWDOWN_HALF: return strategy(p.strategy) + "回撤到減半線";
            case FUNDING_MISSING: return "資金費率未取得";
            case EVENT_UNKNOWN: return "行事曆未取得";
            default: return "波動算不出來";
        }
    }

    private static String limit(Limits.Block b, Plan p) {
        switch (b) {
            case RISK_ABOVE_CAP: return "單筆風險超過" + strategy(p.strategy) + "上限 " + percent(Limits.riskCap(p.strategy));
            case REWARD_RISK_LOW: return "盈虧比低於 2";
            case REWARD_RISK_HIGH: return "盈虧比高於 5";
            default: return "離訊號價太遠，不追";
        }
    }

    private static String slot(Plan p, Board.Row r) {
        switch (p.slot.outcome) {
            case ALREADY_HELD:
                // 沒有持倉卻被擋，是因為同一天的中期訊號排在前面
                if (r.hedge != null && r.hedge.uncovered().signum() > 0) return "避險空單比現貨多，先處理完";
                return r.held() && !(r.onlyLongTerm() && p.signal.direction == Direction.SHORT) ? "這個幣已有持倉" : "中期已有訊號，同一個幣不開第二筆";
            case QUOTA_FULL: return "風險額度已滿（" + percent(RuleConfig.TOTAL_RISK_CAP) + "）";
            case INSUFFICIENT_FUNDS: return "資金不足，跳過";
            default: return "現價已越過止損";
        }
    }

    /**
     * 首頁結論下面那行：今天那句只看中期和短期，長期要另外說。沒有要做的是 null。
     * 到停手線、資料不是今天的，都不說可以買。
     */
    public static String longTermToday(Board b) {
        List<String> sell = new ArrayList<>(), buy = new ArrayList<>();
        for (Board.Row r : b.rows) {
            if (r.longAdvice == LongTerm.Advice.SELL_ALL) sell.add(base(r.symbol()) + aside(r));
            else if (r.longAdvice == LongTerm.Advice.ADJUST && r.longShare < r.check.longTerm.target
                    && r.block == CoinData.Block.NONE && b.longLevel != DrawdownLines.Level.STOP) buy.add(base(r.symbol()));
        }
        if (sell.isEmpty() && buy.isEmpty()) return null;
        return "長期（現貨）：" + (sell.isEmpty() ? "" : String.join("、", sell) + " 要賣出")
                + (sell.isEmpty() || buy.isEmpty() ? "" : "；")
                + (buy.isEmpty() ? "" : String.join("、", buy) + " 低於目標，可以買");
    }

    private static String aside(Board.Row r) {
        String first = closeFirst(r);
        if (first.isEmpty()) return r.mixed() ? "（自己長抱的除外）" : "";
        return "（" + first + (r.mixed() ? "；自己長抱的除外" : "") + "）";
    }

    /** 照規則賣之前要先平多少避險；不用是空的。 */
    public static String closeFirst(Board.Row r) {
        return closeFirst(r.closeFirst());
    }

    /** 只要平一部分時，一定要說平哪一種、平多少。 */
    public static String closeFirst(Exposure.Close c) {
        if (c == null) return "";
        if (c.all) return "先平避險空單";
        String usdt = c.usdt.signum() == 0 ? "" : " " + coins(c.usdt) + " 顆 USDT 本位避險";
        String coin = c.contracts.signum() == 0 ? "" : " " + c.contracts.toPlainString() + " 張幣本位避險（約 " + coins(c.contractCoins) + " 顆）";
        return "先平掉" + coin + (usdt.isEmpty() || coin.isEmpty() ? "" : "和") + usdt;
    }

    /** 避險空單要處理的事，每個幣一句；沒有是空的。 */
    public static List<String> hedgeTrouble(Board b) {
        List<String> out = new ArrayList<>();
        for (Board.Row r : b.rows) if (r.hedgeTrouble()) out.add(base(r.symbol()) + " " + hedge(r));
        return out;
    }

    /** 避險空單要處理、今天又有訊號：兩件事都要說，並講清楚先後。不是這種情況是 null。 */
    public static String signalToo(Board.Row r) {
        if (!r.hedgeTrouble() || !r.main().canOpen()) return null;
        return "今天另有訊號：" + (r.main() == r.shortTerm ? "短期" : "") + verdict(r.main()) + "。先處理好避險空單再看";
    }

    /** 這個幣的避險狀態；沒有避險是 null。 */
    public static String hedge(Board.Row r) {
        return r.hedge == null ? null : hedge(r.hedge, r.coin.price.value, r.hedgeTouched);
    }

    /** @param t 最近的 K 棒碰過什麼；現價已經到了的話，先說現價的 */
    public static String hedge(Exposure e, Double price, Exposure.Touched t) {
        BigDecimal now = price == null ? null : BigDecimal.valueOf(price), over = e.uncovered();
        if (now != null && e.dead(now)) return "避險空單可能已被強平，請到交易所確認";
        if (t == Exposure.Touched.LIQUIDATION) return "價格碰過估算的強平價，請到交易所確認避險還在不在";
        if (e.doubled() != null) return (e.doubled() == Hedge.Kind.COIN ? "幣本位" : "USDT 本位") + "避險有兩筆，可能重複記了，請到帳本處理";
        if (over.signum() > 0) return "避險空單比現貨多 " + coins(over) + " 顆，多的不是避險";
        if (now != null && e.pastPlan(now)) return "已漲到你設的價，照計畫該收掉避險空單";
        if (t == Exposure.Touched.PLAN) return "價格碰過你設的收掉價，請確認避險要不要收";
        if (now != null && e.mergedDead(now)) return "如果是全倉，避險和訊號空單可能已被強平，請到交易所確認";
        if (t == Exposure.Touched.MERGED) return "價格碰過全倉的強平價，如果是全倉，請確認避險和訊號空單還在不在";
        return "避險空單 " + coins(e.hedged) + " 顆";
    }

    /** 幾顆幣：最多 6 位小數，去掉尾端的零。 */
    public static String coins(BigDecimal v) {
        BigDecimal s = v.setScale(6, RoundingMode.HALF_UP).stripTrailingZeros();
        return (s.scale() < 0 ? s.setScale(0) : s).toPlainString();
    }

    /** 長期什麼時候賣；沒有開著的線是 null。 */
    public static String longTermSell(LongTerm.Reading l) {
        if (l == null || l.sellBelow == null) return null;
        return "下一根日線收盤低於 " + price(l.sellBelow) + " 就全部賣出"
                + (l.reduceBelow > l.sellBelow ? "；低於 " + price(l.reduceBelow) + " 先減少" : "") + "。這個價格每天會變";
    }

    /** 持倉今天要做的事；不用動也要說。 */
    public static String stop(StopAdvice s) {
        switch (s.action) {
            case MOVE: return "今天把止損移到 " + price(s.to);
            case EXIT_NOW: return (s.holding.strategy == Strategy.SHORT ? "4 小時" : "日線") + "收盤 " + price(s.close)
                    + " 已越過新止損 " + price(s.to) + "，直接出場";
            case MAYBE_HIT: return "價格碰過止損 " + price(s.to) + "，請確認是否已出場";
            case NO_DATA: return "資料不足，算不出今天的止損";
            case KEEP: return "止損不用動：" + price(s.to);
            default: return s.holding.own ? OWN : "長期持有";
        }
    }

    /** 長期狀態；不適用是 null。 */
    public static String longTerm(Board.Row r) {
        LongTerm.Reading l = r.check.longTerm;
        if (l == null) return null;
        if (l.target == null) return "資料不足";
        return "目標 " + percent(l.target) + "（" + l.onCount + "/4 條線）";
    }

    public static final String OWN = "自己長抱，不照規則賣";
    public static final String LEDGER_UNREADABLE = "帳本讀不到，無法判斷額度";
    public static final String UNTESTED_SHORT = "未回測";
    public static final String UNTESTED = "這個幣沒有回測，規則不一定適用";
}
