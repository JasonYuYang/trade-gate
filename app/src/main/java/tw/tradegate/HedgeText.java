package tw.tradegate;

import tw.tradegate.core.board.Words;
import tw.tradegate.core.ledger.Exposure;
import tw.tradegate.core.ledger.Hedge;
import tw.tradegate.core.ledger.Ledger;
import tw.tradegate.core.ledger.LedgerWords;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/** 避險空單的文字。規格在 docs/hedge.md。 */
final class HedgeText {
    static final String WHAT = "避險是少賠也少賺，不會讓下跌變成賺錢。這裡只幫你記帳和試算，不會建議什麼時候避險；規則也沒有回測過避險。";
    static final String SAME_POSITION = "你同時有避險空單。交易所通常會把同一個合約的空單併成一筆：止損單請填這筆的數量，不要選「全部平倉」，不然避險會一起被平掉。";
    static final String HOW = "手上有 BTC、ETH 現貨想避險：先把現貨記成「長期」，再按那張卡上的「避險」。";

    record Line(String text, boolean warn) {}

    private HedgeText() {}

    static String kind(Hedge.Kind k) {
        return k == Hedge.Kind.COIN ? "用幣押（幣本位）" : "用 USDT 押（USDT 本位）";
    }

    static String unit(Hedge.Kind k) {
        return k == Hedge.Kind.COIN ? " 顆" : " USDT";
    }

    private static String amount(Hedge.Kind k, BigDecimal v) {
        return (k == Hedge.Kind.COIN ? Words.coins(v) : Words.usdt(v.doubleValue())) + unit(k);
    }

    static String size(Hedge h) {
        return h.kind == Hedge.Kind.COIN ? h.size.toPlainString() + " 張（約 " + Words.coins(h.coins()) + " 顆）"
                : Words.coins(h.size) + " 顆";
    }

    static String margin(Hedge h) {
        return amount(h.kind, h.margin);
    }

    static String funding(Hedge h) {
        int s = h.funding.signum();
        return s == 0 ? "還沒填" : (s > 0 ? "收到 " : "付出 ") + amount(h.kind, h.funding.abs());
    }

    static String net(Exposure e) {
        BigDecimal n = e.net();
        int s = n.setScale(6, java.math.RoundingMode.HALF_UP).signum();
        return s == 0 ? "剛好抵掉" : s > 0 ? "等於持有 " + Words.coins(n) + " 顆" : "等於放空 " + Words.coins(n.negate()) + " 顆";
    }

    /** 開下去之後會怎樣。from 是現在的價格。 */
    static List<Line> outcome(Exposure e, Hedge.Kind kind, BigDecimal from, BigDecimal closeAbove) {
        List<Line> out = new ArrayList<>();
        BigDecimal over = e.uncovered(), liq = e.liquidation(kind);
        if (over.signum() > 0) {
            out.add(new Line("空單比長期現貨多 " + Words.coins(over) + " 顆。多的不是避險，是放空，漲了會真的賠；這筆會永久標記「超過現貨」。", true));
        }
        if (liq == null) {
            out.add(new Line("強平價（估算）：押的幣夠多，漲多少都不會強平。沒算手續費和資金費。", false));
        } else {
            double up = liq.doubleValue() / from.doubleValue() - 1;
            out.add(new Line("強平價（估算）：" + Words.price(liq.doubleValue()) + (up > 0 ? "，再漲 " + Words.percent(up) + " 就會到" : "，已經超過了")
                    + "。實際以交易所為準。", up <= 0.2));
            if (closeAbove == null) out.add(new Line("你沒填漲到多少就收掉。漲到強平價，押的會全部賠掉，避險也會消失。", true));
            else if (closeAbove.compareTo(liq) >= 0) out.add(new Line("你填的收掉價比強平價高，還沒到就先被強平了。", true));
        }
        for (String s : new String[] {"0.7", "1.3", "2"}) {
            BigDecimal p = from.multiply(new BigDecimal(s));
            String name = s.equals("0.7") ? "跌 30%" : s.equals("1.3") ? "漲 30%" : "漲一倍";
            boolean dead = e.dead(p);
            out.add(new Line(name + "（" + Words.price(p.doubleValue()) + "）：只有現貨值 " + usdt(e.spot.multiply(p)) + "，加上避險 "
                    + usdt(e.value(p)) + " USDT" + (dead ? "。這時空單已被強平，之後沒有保護" : ""), dead));
        }
        return out;
    }

    private static String usdt(BigDecimal v) {
        return v.signum() < 0 ? "−" + Words.usdt(-v.doubleValue()) : Words.usdt(v.doubleValue());
    }

    /** 平倉前先說結果。 */
    static String closing(Ledger.HedgeClose c) {
        Hedge h = c.closed;
        BigDecimal pnl = h.pnl();
        StringBuilder b = new StringBuilder("平掉 " + size(h) + "：");
        if (h.kind == Hedge.Kind.COIN) {
            b.append(pnl.signum() < 0 ? "▼ 賠 " : "▲ 賺 ").append(Words.coins(pnl.abs())).append(" 顆，約 ")
                    .append(LedgerWords.money(h.usdt(pnl, h.exit))).append("。長期現貨會從 ").append(Words.coins(c.spotBefore))
                    .append(" 變成 ").append(Words.coins(c.spotAfter)).append(" 顆。");
            if (c.missing.signum() > 0) {
                b.append("帳本裡的現貨不夠扣，還差 ").append(Words.coins(c.missing)).append(" 顆，請檢查有沒有漏記。");
            }
        } else {
            b.append(LedgerWords.money(pnl)).append("。");
        }
        BigDecimal over = c.after.uncovered();
        if (over.signum() > 0) b.append("平完後，剩下的避險空單還比現貨多 ").append(Words.coins(over)).append(" 顆。");
        else if (c.after.hedged.signum() == 0) b.append("平完後，這個幣就沒有避險了，漲跌會全部算到現貨上。");
        return b.append("記下去就不能改。").toString();
    }

    /** 賣長期現貨前，如果有避險要先說。@param part 這次賣幾顆 */
    static String selling(Exposure e, BigDecimal part) {
        if (e.hedged.signum() == 0) return "";
        BigDecimal left = e.spot.subtract(part);
        StringBuilder b = new StringBuilder();
        BigDecimal stuck = e.pledged.subtract(left);
        if (stuck.signum() > 0) b.append("其中 ").append(Words.coins(stuck)).append(" 顆押在避險空單裡，實際上要先平倉才能賣。");
        BigDecimal over = e.hedged.subtract(left);
        if (over.signum() > 0) b.append("賣掉後會有 ").append(Words.coins(over)).append(" 顆避險空單沒有現貨可以抵，請一起平掉。");
        return b.toString();
    }
}
