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
    static final String DOUBLED = "交易所裡，同一個幣、同一種合約只會有一筆。先刪掉一筆：按「修改」，再按「整筆刪掉」。如果兩筆都是真的，再把剩下那筆的均價、數量和保證金改成交易所顯示的合計。";
    static final String SAME_POSITION = "你同時有避險空單。交易所通常會把同一個合約的空單併成一筆：止損單請填這筆的數量，不要選「全部平倉」，不然避險會一起被平掉。";
    static final String HOW = "手上有 BTC、ETH 現貨想避險：先把現貨記成「長期」，再按那張卡上的「避險」。";

    static final String TOUCHED = "價格衝上去又掉回來，App 看不到交易所有沒有平掉。已經沒了，就按「平倉」記下來；還在的話，按「修改」再存一次，這個提醒就會消失。";
    static final String MAYBE_GONE = "價格碰過強平價或收掉價，原本那筆可能已經不在。不在的話，先到帳本按「平倉」記下來，再記這筆，不然顆數會算太多。";
    static final String STILL_THERE = "存下去代表你到交易所看過，這筆避險還在。之前碰過的價格就不再提醒。";

    static final String ABOVE_LIQUIDATION = "你填的收掉價比強平價高，還沒到就先被強平了。";

    record Line(String text, boolean warn) {}

    private HedgeText() {}

    static String kind(Hedge.Kind k) {
        return k == Hedge.Kind.COIN ? "用幣押（幣本位）" : "用 USDT 押（USDT 本位）";
    }

    /** 強平和漲跌都照這個價格算，所以一定要說是什麼時候的；超過一小時就是舊的。 */
    static Line price(Double price, long at, long now, java.time.ZoneId zone) {
        if (price == null) return new Line("現價未取得，看不出是不是已經超過強平價。", true);
        boolean old = old(at, now);
        return new Line((old ? "⚠ 現價是舊的：" : "現價 ") + Words.price(price) + "（" + LedgerWords.when(at, now, zone) + " 讀取）"
                + (old ? "。避險的賺賠和強平提醒都照它算，請先回首頁按「更新」。" : ""), old);
    }

    static boolean old(long at, long now) {
        return now - at > tw.tradegate.rules.RuleConfig.HOUR_MS;
    }

    /** 均價可能除不盡，格子裡放 8 位有效數字就夠核對。 */
    static String entry(Hedge h) {
        return tw.tradegate.core.ledger.Amounts.plain(h.entry.round(new java.math.MathContext(8)));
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

    static String funding(Hedge h, BigDecimal v) {
        int s = v.signum();
        return s == 0 ? "還沒填" : (s > 0 ? "收到 " : "付出 ") + amount(h.kind, v.abs());
    }

    static String net(Exposure e) {
        BigDecimal n = e.net();
        int s = n.setScale(6, java.math.RoundingMode.HALF_UP).signum();
        return s == 0 ? "剛好抵掉" : s > 0 ? "等於持有 " + Words.coins(n) + " 顆" : "等於放空 " + Words.coins(n.negate()) + " 顆";
    }

    /** 抵掉幾成。把 1 張當成 1 顆的人，看這一句就會發現。 */
    static String covered(Exposure e) {
        if (e.spot.signum() == 0) return "帳本裡沒有長期現貨，這是單純放空 " + Words.coins(e.hedged) + " 顆。";
        double part = e.hedged.doubleValue() / e.spot.doubleValue();
        return "長期現貨 " + Words.coins(e.spot) + " 顆，一共避險 " + Words.coins(e.hedged) + " 顆（"
                + (part < 0.001 ? "不到 0.1%" : Words.percent(Math.round(part * 1000) / 1000.0)) + "）" + (e.signalShort.signum() > 0 ? "，另有訊號空單 " + Words.coins(e.signalShort) + " 顆" : "")
                + (e.midSpot.signum() > 0 ? "，另有中期現貨 " + Words.coins(e.midSpot) + " 顆" : "") + "，全部加起來" + net(e) + "。";
    }

    /** 開下去之後會怎樣。from 是現在的價格（補記以前開的單，不能從進場價算）；讀不到現價才用進場價。 */
    static List<Line> outcome(Exposure e, Hedge.Kind kind, BigDecimal from, boolean kept) {
        Hedge h = e.first(kind);
        BigDecimal closeAbove = h.closeAbove; // 加開沒填的話，是原本那個
        List<Line> out = new ArrayList<>();
        boolean little = e.spot.signum() > 0 && e.hedged.compareTo(e.spot.multiply(new BigDecimal("0.05"))) < 0;
        out.add(new Line(covered(e), little));
        if (little && kind == Hedge.Kind.COIN) {
            out.add(new Line("避險很少，請確認單位：填的是「張」，不是顆。全部避險約要 "
                    + e.spot.multiply(from).divide(Hedge.face(e.symbol), 0, java.math.RoundingMode.DOWN).toPlainString() + " 張。", true));
        }
        BigDecimal over = e.uncovered(), liq = e.liquidation(kind);
        if (over.signum() > 0) {
            out.add(new Line("空單比長期現貨多 " + Words.coins(over) + " 顆。多的不是避險，是放空，漲了會真的賠；這筆會永久標記「超過現貨」。", true));
        }
        if (e.pledged.subtract(e.spot).signum() > 0) {
            out.add(new Line("押的幣共 " + Words.coins(e.pledged) + " 顆，比帳本裡的長期現貨多。多填了，強平價會算得太樂觀。", true));
        }
        if (liq == null) {
            out.add(new Line("強平價（估算）：押的幣夠多，漲多少都不會強平。沒算手續費和資金費。", false));
        } else {
            double up = liq.doubleValue() / from.doubleValue() - 1;
            if (up <= 0) out.add(new Line("現價已經超過強平價，這筆可能已經被強平，請到交易所確認。", true));
            out.add(new Line("強平價（估算）：" + Words.price(liq.doubleValue()) + (up > 0 ? "，再漲 " + Words.percent(up) + " 就會到" : "")
                    + "。實際以交易所為準。", up <= 0.2));
            if (kept && closeAbove != null) out.add(new Line("沿用原本的收掉價 " + Words.price(closeAbove.doubleValue()) + "。", false));
            if (closeAbove == null) out.add(new Line("你沒填漲到多少就收掉。漲到強平價，押的會全部賠掉，避險也會消失。", true));
            else if (closeAbove.compareTo(liq) >= 0) out.add(new Line(ABOVE_LIQUIDATION, true));
            if (closeAbove != null && closeAbove.compareTo(from) <= 0) out.add(new Line("現價已經超過你填的收掉價。", true));
        }
        BigDecimal both = kind == Hedge.Kind.USDT ? e.mergedLiquidation() : null;
        if (both != null) {
            out.add(new Line("你還有訊號空單。如果是全倉，兩筆會併在一起，強平價約 " + Words.price(both.doubleValue())
                    + (both.compareTo(from) <= 0 ? "，現價已經超過了。" : "，和上面的不同，請以這個為準。"), true));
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

    /** 修改之前先說會變怎樣；只改備註、又沒有要提醒的是 null。 */
    static String editing(Hedge old, BigDecimal oldFunding, Exposure before, Exposure after, BigDecimal funding, BigDecimal price, boolean touched) {
        Hedge.Kind k = old.kind;
        Hedge now = null;
        for (Hedge h : after.hedges) if (h.id.equals(old.id)) now = h;
        List<String> out = new ArrayList<>();
        if (now.size.compareTo(old.size) != 0) out.add("數量 " + size(old) + " → " + size(now) + "。" + covered(after));
        if (now.entry.compareTo(old.entry) != 0) out.add("均價 " + Words.price(old.entry.doubleValue()) + " → " + Words.price(now.entry.doubleValue()));
        if (now.margin.compareTo(old.margin) != 0) out.add("保證金 " + margin(old) + " → " + margin(now));
        BigDecimal was = before.liquidation(k), liq = after.liquidation(k);
        if (!out.isEmpty()) out.add("強平價（估算） " + price(was) + " → " + price(liq));
        if (liq != null && price != null && price.compareTo(liq) >= 0) out.add("⚠ 現價已經超過強平價。保證金要填補完的「總數」，不是這次補的。");
        if (liq != null && now.closeAbove != null && now.closeAbove.compareTo(liq) >= 0) out.add("⚠ " + ABOVE_LIQUIDATION);
        if (now.closeAbove != null && price != null && price.compareTo(now.closeAbove) >= 0
                && (old.closeAbove == null || old.closeAbove.compareTo(now.closeAbove) != 0)) {
            out.add("⚠ 現價已經超過你填的收掉價，存下去首頁就會叫你收掉避險。");
        }
        if (now.margin.signum() > 0 && k == Hedge.Kind.COIN && after.pledged.compareTo(after.spot) > 0 && before.pledged.compareTo(after.pledged) != 0) {
            out.add("⚠ 押的幣比帳本裡的長期現貨多。");
        }
        if (funding.compareTo(oldFunding) != 0) {
            out.add("資金費 " + funding(old, oldFunding) + " → " + funding(old, funding));
            BigDecimal whole = k == Hedge.Kind.COIN ? now.coins() : now.size.multiply(now.entry);
            if (funding.abs().compareTo(whole.multiply(new BigDecimal("0.1"))) > 0) {
                out.add("⚠ 資金費超過這個倉位的 10%，請確認單位是" + unit(k) + "。");
            }
        }
        if (touched) out.add(STILL_THERE);
        return out.isEmpty() ? null : String.join("\n", out);
    }

    private static String price(BigDecimal v) {
        return v == null ? "不會強平" : Words.price(v.doubleValue());
    }

    /** 平倉前先說結果。 */
    static String closing(Ledger.HedgeClose c) {
        Hedge h = c.closed;
        BigDecimal pnl = h.pnl();
        StringBuilder b = new StringBuilder();
        BigDecimal liq = c.liquidation;
        if (!h.liquidated && liq != null && h.exit.compareTo(liq) >= 0) {
            b.append("⚠ 這個價格已經超過估算的強平價 ").append(Words.price(liq.doubleValue()))
                    .append("，通常早就被強平了。請確認「怎麼結束的」有沒有選對。\n");
        } else if (h.liquidated && (liq == null || h.exit.compareTo(liq.multiply(new BigDecimal("0.9"))) < 0)) {
            b.append("⚠ 照你記的保證金，").append(liq == null ? "這筆不會被強平" : "要漲到約 " + Words.price(liq.doubleValue()) + " 才會被強平")
                    .append("。記成強平會把保證金全部算成賠掉，請再確認一次。\n");
        }
        if (c.beforeAdd) b.append("⚠ 你在這個時間之後加開過。均價已經是加開後的，這次的賺賠會和交易所不同，全部平完才會對上。\n");
        String warn = "";
        b.append("平掉 ").append(size(h)).append("：");
        if (h.kind == Hedge.Kind.COIN) {
            b.append(pnl.signum() < 0 ? "▼ 賠 " : "▲ 賺 ").append(Words.coins(pnl.abs())).append(" 顆，約 ")
                    .append(LedgerWords.money(h.usdt(pnl, h.exit))).append("。長期現貨會從 ").append(Words.coins(c.spotBefore))
                    .append(" 變成 ").append(Words.coins(c.spotAfter)).append(" 顆。");
            if (c.missing.signum() > 0) {
                warn = "\n⚠ 帳本裡的現貨不夠扣，還差 " + Words.coins(c.missing) + " 顆，請檢查有沒有漏記。";
            }
        } else {
            b.append(LedgerWords.money(pnl)).append("。");
        }
        BigDecimal over = c.after.uncovered();
        if (over.signum() > 0) warn += "\n⚠ 平完後，剩下的避險空單還比現貨多 " + Words.coins(over) + " 顆。";
        else if (c.after.hedged.signum() == 0) b.append("平完後，這個幣就沒有避險了，漲跌會全部算到現貨上。");
        if (h.from() && c.after.has(h.kind)) b.append("全倉的話，請到「修改」把保證金改回帳戶裡的總數。");
        return b.append("記下去就不能改。").append(warn).toString();
    }

    /** 賣長期現貨前，如果有避險要先說。@param part 這次賣幾顆 */
    static String selling(Exposure e, BigDecimal part) {
        if (e.hedged.signum() == 0) return "";
        // 只說一個動作：押的幣要拿回來、空單要有現貨抵，是同一次平倉，分兩句會平兩次
        Exposure.Close c = e.closeFirst(e.spot.subtract(part));
        if (c == null) return "";
        return "\n⚠ 賣這 " + Words.coins(part) + " 顆之前，要" + Words.closeFirst(c) + (c.all ? "，不然空單沒有現貨可以抵。" : "；剩下的避險就還有現貨可以抵。");
    }
}
