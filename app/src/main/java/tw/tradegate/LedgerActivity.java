package tw.tradegate;

import android.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import tw.tradegate.core.board.Board;
import tw.tradegate.core.board.StopAdvice;
import tw.tradegate.core.board.Words;
import tw.tradegate.core.ledger.Exposure;
import tw.tradegate.core.ledger.Hedge;
import tw.tradegate.core.ledger.Ledger;
import tw.tradegate.core.ledger.LedgerException;
import tw.tradegate.core.ledger.LedgerWords;
import tw.tradegate.core.ledger.Stats;
import tw.tradegate.core.ledger.StopDuty;
import tw.tradegate.core.ledger.Trade;
import tw.tradegate.core.ledger.Violation;
import tw.tradegate.rules.DrawdownLines;
import tw.tradegate.rules.Strategy;

import java.math.BigDecimal;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 模擬帳本：未結束的單、成績和停手線、歷史。 */
public class LedgerActivity extends BaseActivity {
    /** 一次畫太多筆會卡，舊的按「再看」才畫。 */
    private static final int STEP = 20;
    private static final String SHOWN = "shown";

    /** 背景讀好的一份內容。 */
    private static final class Page {
        /** 整本讀不到的原因；讀得到是 null。 */
        String error;
        boolean lost;
        long now;
        final List<Trade> open = new ArrayList<>(), closed = new ArrayList<>();
        final Map<String, StopAdvice> advice = new HashMap<>();
        final Map<String, Long> due = new HashMap<>();
        final Map<String, Exposure> hedged = new java.util.LinkedHashMap<>();
        final Map<String, BigDecimal> funding = new HashMap<>();
        final List<Hedge> pastHedges = new ArrayList<>();
        final Map<String, Board.Row> rows = new HashMap<>();
        /** 長期的單：今天的狀態，和什麼時候賣。 */
        /** 照長期規則今天要賣的。 */
        final java.util.Set<String> mustSell = new java.util.HashSet<>();
        final Map<String, String> words = new HashMap<>(), sell = new HashMap<>();
        final List<Stats> stats = new ArrayList<>();
    }

    private final ZoneId zone = ZoneId.systemDefault();
    private int shown = STEP, loads;

    @Override
    protected String title() {
        return "模擬帳本";
    }

    @Override
    protected void onCreate(Bundle state) {
        if (state != null) shown = state.getInt(SHOWN, STEP);
        super.onCreate(state);
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt(SHOWN, shown);
    }

    @Override
    protected void build() {
        int id = ++loads;
        App app = App.get(this);
        load(() -> read(app), p -> {
            if (id == loads) show(p); // 比較早開始的那次不能蓋掉新的
        });
    }

    private static Page read(App app) {
        Page p = new Page();
        p.now = app.clock.now();
        try {
            Board board = app.board(); // 先算看板：裡面會檢查有沒有該移沒移的止損
            Ledger l = app.ledger();
            p.lost = l.lossUnconfirmed();
            for (Trade t : l.trades()) (t.isOpen() ? p.open : p.closed).add(t);
            p.hedged.putAll(l.exposures());
            for (Hedge h : l.hedges()) {
                if (h.isOpen()) p.funding.put(h.id, l.fundingTotal(h.id));
                else p.pastHedges.add(h);
                if (!p.hedged.containsKey(h.symbol)) p.hedged.put(h.symbol, l.exposure(h.symbol)); // 全平了也要看得到總帳
            }
            p.pastHedges.sort(Comparator.comparingLong((Hedge h) -> h.closedAt).reversed());
            for (Board.Row r : board.rows) {
                p.rows.put(r.symbol(), r);
                for (StopAdvice a : r.stops) {
                    p.advice.put(a.holding.id, a);
                    if (a.action == StopAdvice.Action.NONE) {
                        p.words.put(a.holding.id, Face.stopWords(a, r, false));
                        if (Face.sell(a, r)) p.mustSell.add(a.holding.id);
                        if (Face.sell(a, r)) p.sell.put(a.holding.id, "想自己長抱、不照規則賣，按「修改」可以改。");
                        else if (!a.holding.own) p.sell.put(a.holding.id, Words.longTermSell(r.check.longTerm));
                    }
                    p.due.put(a.holding.id, StopDuty.dueAt(r, a));
                }
            }
            List<String> coins = app.watchlist().symbols();
            for (Strategy s : Strategy.values()) p.stats.add(l.stats(s, coins, app.settings.risk()));
            p.open.sort(Comparator.comparingInt(t -> order(t, p)));
            p.closed.sort(Comparator.comparingLong((Trade t) -> t.closedAt).reversed());
        } catch (LedgerException e) {
            p.error = LedgerWords.error(e.code);
        } catch (RuntimeException e) {
            android.util.Log.w("trade-gate", "ledger page", e);
            p.error = "讀不到帳本檔案。請重開 App 再試一次";
        }
        return p;
    }

    /** 越前面越該先看：要動手的止損、照長期規則要賣的、其他。 */
    private static int order(Trade t, Page p) {
        return urgent(p.advice.get(t.id)) ? 0 : p.mustSell.contains(t.id) ? 1 : 2;
    }

    private static boolean urgent(StopAdvice a) {
        return a != null && (a.action == StopAdvice.Action.MOVE || a.action == StopAdvice.Action.EXIT_NOW
                || a.action == StopAdvice.Action.MAYBE_HIT);
    }

    private void show(Page p) {
        content.removeAllViews();
        if (p.error != null) {
            LinearLayout c = Ui.card(this);
            c.addView(Ui.warn(this, p.error));
            c.addView(Ui.note(this, "這段時間不會說「可開」，因為不知道額度剩多少。"), Ui.gap(this, 6));
            content.addView(c, Ui.gap(this, 8));
            return;
        }
        if (p.lost) content.addView(lost(), Ui.gap(this, 8));
        content.addView(LedgerUi.buttons(this,
                Ui.button(this, "＋ 記一筆", true, () -> startActivity(new Intent(this, TradeActivity.class))),
                Ui.button(this, "匯出、匯入", false, () -> startActivity(new Intent(this, TransferActivity.class)))),
                Ui.gap(this, 8));
        if (p.open.isEmpty() && p.closed.isEmpty() && p.hedged.isEmpty() && p.pastHedges.isEmpty()) {
            LinearLayout c = Ui.card(this);
            c.addView(Ui.heading(this, "還沒有單"));
            c.addView(Ui.body(this, "照今天的計畫記第一筆，之後這裡會算賺賠、回撤和停手線。"), Ui.gap(this, 6));
            c.addView(Ui.note(this, "這裡只是紀錄，不會真的下單。"), Ui.gap(this, 6));
            content.addView(c, Ui.gap(this, 10));
            return;
        }
        // 停手最重要，放在最前面
        for (Stats s : p.stats) if (s.level == DrawdownLines.Level.STOP) content.addView(halted(s, p), Ui.gap(this, 10));

        if (!p.hedged.isEmpty()) section("避險（現貨加空單）");
        for (Exposure e : p.hedged.values()) content.addView(hedged(e, p), Ui.gap(this, 8));

        section("未結束（" + p.open.size() + "）");
        if (p.open.isEmpty()) content.addView(Ui.note(this, "目前沒有持倉。"), Ui.gap(this, 4));
        for (Trade t : p.open) content.addView(open(t, p), Ui.gap(this, 8));
        if (p.hedged.isEmpty()) content.addView(Ui.note(this, HedgeText.HOW), Ui.gap(this, 6));

        section("成績");
        content.addView(Ui.note(this, LedgerWords.R_MEANING), Ui.gap(this, 4));
        for (Stats s : p.stats) content.addView(stats(s), Ui.gap(this, 8));

        if (!p.pastHedges.isEmpty()) pastHedges(p);

        section("已出場（" + p.closed.size() + "）");
        if (p.closed.isEmpty()) content.addView(Ui.note(this, "還沒有出場的單。"), Ui.gap(this, 4));
        LinearLayout old = Ui.card(this);
        old.setPadding(Ui.dp(this, 14), 0, 0, 0);
        for (int i = 0; i < Math.min(shown, p.closed.size()); i++) {
            if (i > 0) old.addView(Ui.hairline(this));
            old.addView(closed(p.closed.get(i), p));
        }
        if (!p.closed.isEmpty()) content.addView(old, Ui.gap(this, 8));
        if (shown < p.closed.size()) {
            content.addView(Ui.button(this, "再看 " + Math.min(STEP, p.closed.size() - shown) + " 筆", false, () -> {
                shown += STEP;
                show(p);
            }), Ui.gap(this, 8));
        }
    }

    private void section(String name) {
        content.addView(Ui.heading(this, name), Ui.gap(this, 22));
    }

    private LinearLayout lost() {
        LinearLayout c = Ui.card(this);
        c.addView(Ui.warn(this, "帳本存檔壞掉了，現在是一本空的。原文有留備份。"));
        c.addView(Ui.body(this, "可以先匯出原文，或匯入以前的備份。確認之前，今天的訊號都顯示「無法判斷」。"), Ui.gap(this, 6));
        c.addView(LedgerUi.buttons(this,
                Ui.button(this, "看備份", false, () -> startActivity(new Intent(this, TransferActivity.class))),
                Ui.button(this, "用現在的帳本", false, () -> confirm("用現在的帳本繼續？",
                        "請確認未結束的單都記回來了，不然額度會算錯。備份不會刪。", "用現在的",
                        () -> App.get(this).ledger().confirmLoss()))), Ui.gap(this, 10));
        return c;
    }

    // ---- 未結束 ----

    private LinearLayout open(Trade t, Page p) {
        LinearLayout c = Ui.card(this);
        c.addView(Ui.heading(this, Words.base(t.symbol) + "　" + LedgerWords.kind(t)));
        StopAdvice a = p.advice.get(t.id);
        if (a == null) {
            c.addView(Ui.warn(this, p.lost ? "先確認帳本，才會算今天的止損" : "不在觀察清單，算不出今天要做什麼。請先加回清單"),
                    Ui.gap(this, 4));
        } else if (urgent(a) || a.action == StopAdvice.Action.NO_DATA) {
            c.addView(Ui.warn(this, Words.stop(a)), Ui.gap(this, 4));
        } else {
            String words = p.words.getOrDefault(t.id, Words.stop(a));
            c.addView(p.mustSell.contains(t.id) ? Ui.warn(this, words) : Ui.body(this, words), Ui.gap(this, 4));
            if (p.sell.get(t.id) != null) c.addView(Ui.note(this, p.sell.get(t.id)), Ui.gap(this, 2));
        }
        if (p.due.get(t.id) != null) {
            c.addView(Ui.note(this, LedgerWords.when(p.due.get(t.id), p.now, zone) + " 前沒移，會記成違規。"), Ui.gap(this, 2));
        }
        c.addView(Ui.pair(this, "進場價", price(t.entry)), Ui.gap(this, 6));
        c.addView(Ui.pair(this, "數量", t.qty.toPlainString()));
        c.addView(Ui.pair(this, "金額", Words.usdt(t.notional().doubleValue()) + " USDT"));
        if (t.currentStop() != null) {
            c.addView(Ui.pair(this, "現在的止損", price(t.currentStop())));
            c.addView(Ui.pair(this, "占用風險", Words.percent(t.occupiedRisk())));
        }
        c.addView(Ui.pair(this, "進場時間", LedgerWords.when(t.openedAt, p.now, zone)));
        extras(c, t, p);
        // 今天要做的那一件用藍底
        boolean leave = a != null && (a.action == StopAdvice.Action.EXIT_NOW || a.action == StopAdvice.Action.MAYBE_HIT);
        View exit = act("出場", t, TradeActivity.CLOSE, leave), note = act(t.strategy == Strategy.LONG_TERM ? "修改" : "備註", t, TradeActivity.NOTE, false);
        View hedge = Ui.button(this, "避險", false, () -> startActivity(HedgeActivity.open(this, t.symbol)));
        hedge.setContentDescription(Words.base(t.symbol) + " 避險");
        c.addView(t.currentStop() == null ? LedgerUi.buttons(this, exit, hedge, note)
                : LedgerUi.buttons(this, act("移動止損", t, TradeActivity.MOVE, a != null && a.action == StopAdvice.Action.MOVE), exit, note), Ui.gap(this, 10));
        return c;
    }

    // ---- 避險 ----

    /** 現價現在就在線上面，不是衝上去又掉回來。 */
    private static boolean reached(Exposure e, Double price, Exposure.Touched t) {
        if (price == null) return false;
        BigDecimal now = BigDecimal.valueOf(price);
        if (t == Exposure.Touched.LIQUIDATION) return e.dead(now); // 標題說的是強平價，不能因為過了收掉價就不教怎麼處理
        return e.dead(now) || e.pastPlan(now) || e.mergedDead(now);
    }

    private LinearLayout hedged(Exposure e, Page p) {
        LinearLayout c = Ui.card(this);
        Board.Row row = p.rows.get(e.symbol);
        Double price = row == null ? null : row.coin.price.value;
        c.addView(Ui.heading(this, Words.base(e.symbol) + "　" + (e.hedges.isEmpty() ? "避險已全部平倉" : HedgeText.net(e))));
        if (row != null && row.hedgeTrouble() || e.doubled() != null || e.uncovered().signum() > 0) c.addView(Ui.warn(this, "⚠ " + Words.hedge(e, price, row == null ? Exposure.Touched.NONE : row.hedgeTouched)), Ui.gap(this, 4));
        if (row != null && row.hedgeTouched != Exposure.Touched.NONE && !reached(e, price, row.hedgeTouched)) c.addView(Ui.note(this, HedgeText.TOUCHED), Ui.gap(this, 2));
        if (e.doubled() != null) c.addView(Ui.note(this, HedgeText.DOUBLED), Ui.gap(this, 2));
        c.addView(Ui.pair(this, "長期現貨", Words.coins(e.spot) + " 顆"), Ui.gap(this, 6));
        if (e.midSpot.signum() > 0) c.addView(Ui.pair(this, "中期現貨", Words.coins(e.midSpot) + " 顆"));
        if (!e.hedges.isEmpty()) c.addView(Ui.pair(this, "避險空單", Words.coins(e.hedged) + " 顆"));
        if (e.signalShort.signum() > 0) c.addView(Ui.pair(this, "訊號空單", Words.coins(e.signalShort) + " 顆"));
        if (e.pledged.signum() > 0) c.addView(Ui.pair(this, "押著的幣（現貨的一部分）", Words.coins(e.pledged) + " 顆"));
        if (price == null) {
            c.addView(Ui.note(this, "現價未取得，算不出賺賠。"), Ui.gap(this, 4));
        } else {
            BigDecimal now = BigDecimal.valueOf(price), spot = e.spotPnl(now), hedge = e.hedgePnl(now), all = spot.add(hedge);
            if (e.spot.signum() > 0) money(c, "現貨賺賠", spot);
            if (e.soldPnl != null) money(c, "已賣掉或付掉的現貨", e.soldPnl);
            if (!e.hedges.isEmpty()) money(c, "避險賺賠", hedge);
            if (e.pastPnl != null) money(c, "已平倉的避險", e.pastPnl);
            if (e.soldPnl != null) all = all.add(e.soldPnl);
            if (e.pastPnl != null) all = all.add(e.pastPnl);
            money(c, "合計", all);
            HedgeText.Line read = HedgeText.price(price, row.coin.price.fetchedAt, App.get(this).clock.now(), java.time.ZoneId.systemDefault());
            c.addView(read.warn() ? Ui.warn(this, read.text()) : Ui.note(this, read.text()), Ui.gap(this, 2));
            c.addView(Ui.note(this, "照現貨價估算，合約的價格會差一點。"), Ui.gap(this, 2));
        }
        for (Hedge.Kind k : Hedge.Kind.values()) {
            BigDecimal liq = e.liquidation(k);
            if (liq != null) c.addView(Ui.pair(this, (k == Hedge.Kind.COIN ? "幣本位" : "USDT 本位") + "強平價（估算）", price(liq)));
        }
        if (e.signalShort.signum() > 0) {
            BigDecimal both = e.mergedLiquidation();
            if (both != null) c.addView(Ui.pair(this, "和訊號空單併倉時的強平價", price(both)));
            if (both != null) c.addView(Ui.note(this, "這是保證金沒有另外加的算法，全倉請看這個。"), Ui.gap(this, 2));
            if (e.has(Hedge.Kind.USDT)) c.addView(Ui.note(this, HedgeText.SAME_POSITION), Ui.gap(this, 4));
        }
        for (Hedge h : e.hedges) {
            c.addView(Ui.hairline(this), Ui.gap(this, 10));
            c.addView(Ui.body(this, (h.kind == Hedge.Kind.COIN ? "幣本位 " : "USDT 本位 ") + HedgeText.size(h)), Ui.gap(this, 8));
            c.addView(Ui.pair(this, "進場均價", price(h.entry)));
            c.addView(Ui.pair(this, "保證金", HedgeText.margin(h)));
            c.addView(Ui.pair(this, "漲到多少就收掉", h.closeAbove == null ? "沒填" : price(h.closeAbove)));
            c.addView(Ui.pair(this, "資金費（到現在合計）", HedgeText.funding(h, p.funding.get(h.id))));
            c.addView(Ui.pair(this, "進場時間", LedgerWords.when(h.openedAt, p.now, zone)));
            if (h.beyondSpot) c.addView(Ui.warn(this, "開的時候超過現貨"), Ui.gap(this, 2));
            if (!h.note.isEmpty()) c.addView(Ui.note(this, "備註：" + h.note), Ui.gap(this, 4));
            View close = Ui.button(this, "平倉", false, () -> startActivity(HedgeActivity.close(this, h.id)));
            close.setContentDescription(Words.base(h.symbol) + " 避險平倉");
            View edit = Ui.button(this, "修改", false, () -> startActivity(HedgeActivity.edit(this, h.id)));
            edit.setContentDescription(Words.base(h.symbol) + " 修改避險");
            c.addView(LedgerUi.buttons(this, close, edit), Ui.gap(this, 8));
        }
        return c;
    }

    private void money(LinearLayout to, String name, BigDecimal v) {
        to.addView(Ui.pair(this, name, LedgerWords.money(v), LedgerUi.tone(v.signum())));
    }

    /** 避險的成績另外列：混進勝率和連虧會誤觸停手線，不列又會看不到賠了多少。 */
    private void pastHedges(Page p) {
        section("已平倉的避險（" + p.pastHedges.size() + "）");
        LinearLayout c = Ui.card(this);
        BigDecimal sum = BigDecimal.ZERO;
        for (Hedge h : p.pastHedges) sum = sum.add(h.usdt(h.pnl(), h.exit));
        c.addView(Ui.pair(this, "賺賠合計", LedgerWords.money(sum), LedgerUi.tone(sum.signum())));
        c.addView(Ui.note(this, "不算進勝率、連虧和停手線。要和現貨的賺賠一起看。"), Ui.gap(this, 2));
        for (Hedge h : p.pastHedges) {
            BigDecimal pnl = h.usdt(h.pnl(), h.exit);
            c.addView(Ui.hairline(this), Ui.gap(this, 8));
            c.addView(Ui.body(this, Words.base(h.symbol) + "　" + (h.kind == Hedge.Kind.COIN ? "幣本位 " : "USDT 本位 ") + HedgeText.size(h)), Ui.gap(this, 6));
            c.addView(LedgerUi.result(this, LedgerWords.money(pnl), pnl.signum()));
            c.addView(Ui.note(this, "進場 " + price(h.entry) + "　" + LedgerWords.when(h.openedAt, p.now, zone)), Ui.gap(this, 4));
            c.addView(Ui.note(this, (h.liquidated ? "被強平 " : "平倉 ") + price(h.exit) + "　" + LedgerWords.when(h.closedAt, p.now, zone)));
            c.addView(Ui.note(this, "資金費：" + HedgeText.funding(h, h.funding)));
            if (h.beyondSpot) c.addView(Ui.warn(this, "開的時候超過現貨"), Ui.gap(this, 2));
            if (!h.note.isEmpty()) c.addView(Ui.note(this, "備註：" + h.note), Ui.gap(this, 2));
        }
        content.addView(c, Ui.gap(this, 8));
    }

    private View act(String name, Trade t, String mode, boolean primary) {
        View b = Ui.button(this, name, primary, () -> startActivity(TradeActivity.on(this, mode, t.id)
                .putExtra(TradeActivity.KEEPING, t.isOpen() && t.strategy == Strategy.LONG_TERM)));
        b.setContentDescription(Words.base(t.symbol) + " " + name);
        return b;
    }

    private void extras(LinearLayout c, Trade t, Page p) {
        for (Violation v : t.violations) {
            c.addView(Ui.warn(this, "違規：" + LedgerWords.violation(v.kind) + "（" + LedgerWords.when(v.at, p.now, zone) + "）"),
                    Ui.gap(this, 2));
        }
        if (!t.note.isEmpty()) c.addView(Ui.note(this, "備註：" + t.note), Ui.gap(this, 4));
    }

    private static String price(BigDecimal v) {
        return Words.price(v.doubleValue());
    }

    // ---- 成績 ----

    private LinearLayout stats(Stats s) {
        LinearLayout c = Ui.card(this);
        String name = Words.strategy(s.strategy);
        if (s.count == 0) {
            c.addView(Ui.heading(this, name));
            c.addView(Ui.note(this, s.open == 0 ? "還沒有單。" : "未結束 " + s.open + " 筆，還沒有出場的，算不出成績。"), Ui.gap(this, 4));
            own(c, s);
            if (s.violations > 0) c.addView(Ui.pair(this, "違規", violations(s)));
            c.addView(Ui.note(this, LedgerWords.thresholds(s.strategy, s.strict)), Ui.gap(this, 4));
            return c;
        }
        c.addView(Ui.heading(this, name + "　" + LedgerWords.level(s)));
        c.addView(Ui.pair(this, "已出場", s.count + " 筆（賺 " + s.wins + "、賠 " + s.losses
                + (s.breakevens > 0 ? "、打平 " + s.breakevens : "") + "）"), Ui.gap(this, 4));
        c.addView(Ui.pair(this, "勝率", Words.percent(s.winRate)));
        c.addView(Ui.pair(this, "賺賠合計", LedgerWords.money(s.pnl), LedgerUi.tone(s.pnl.signum())));
        if (s.averageR != null) {
            c.addView(Ui.pair(this, "平均每筆", LedgerWords.r(s.averageR), LedgerUi.tone((int) Math.signum(s.averageR))));
            c.addView(Ui.pair(this, "倍數合計", LedgerWords.r(s.totalR), LedgerUi.tone((int) Math.signum(s.totalR))));
        } else {
            c.addView(Ui.note(this, "長期沒有止損，不算「幾倍風險」。"), Ui.gap(this, 4));
        }
        c.addView(Ui.pair(this, "目前回撤", Words.percent(s.drawdown)));
        c.addView(Ui.pair(this, "最大回撤", Words.percent(s.maxDrawdown)));
        c.addView(Ui.pair(this, "目前連虧", s.lossStreak + " 筆（最多 " + s.maxLossStreak + "）"));
        c.addView(Ui.pair(this, "違規", violations(s)));
        own(c, s);
        c.addView(Ui.note(this, "停手線：" + LedgerWords.thresholds(s.strategy, s.strict)), Ui.gap(this, 4));
        return c;
    }

    /** 沒照規則的不混進成績，但賺賠一定要看得到。 */
    private void own(LinearLayout c, Stats s) {
        if (s.ownCount == 0) return;
        c.addView(Ui.pair(this, "另有自己長抱的 " + s.ownCount + " 筆", LedgerWords.money(s.ownPnl), LedgerUi.tone(s.ownPnl.signum())));
        c.addView(Ui.note(this, "不照規則買賣，所以不算進上面的成績和停手線。"), Ui.gap(this, 2));
    }

    private static String violations(Stats s) {
        return s.violations == 0 ? "0 次" : s.violations + " 次，共 " + s.violatedTrades + " 筆單";
    }

    private LinearLayout halted(Stats s, Page p) {
        LinearLayout c = Ui.card(this);
        String name = Words.strategy(s.strategy);
        c.addView(Ui.heading(this, name + "停手"));
        c.addView(Ui.warn(this, "目前回撤 " + Words.percent(s.drawdown) + "，連虧 " + s.lossStreak + " 筆。"), Ui.gap(this, 4));
        c.addView(Ui.body(this, LedgerWords.halted(s, p.now, zone)), Ui.gap(this, 6));
        c.addView(Ui.note(this, LedgerWords.thresholds(s.strategy, s.strict)), Ui.gap(this, 6));
        c.addView(Ui.note(this, LedgerWords.RESTART), Ui.gap(this, 6));
        App app = App.get(this);
        c.addView(Ui.button(this, "我看過了，" + name + "重新開始", false, () -> confirm(name + "重新開始計算？", LedgerWords.RESTART, "重新開始",
                () -> app.ledger().acknowledgeHalt(s.strategy, app.watchlist().symbols(), app.settings.risk()))),
                Ui.gap(this, 10));
        return c;
    }

    private void confirm(String title, String message, String yes, Runnable work) {
        new AlertDialog.Builder(this).setTitle(title).setMessage(message).setNegativeButton("先不要", null)
                .setPositiveButton(yes, (d, i) -> load(() -> LedgerUi.change(this, work), error -> {
                    if (error != null) Toast.makeText(this, error, Toast.LENGTH_LONG).show();
                    build();
                })).show();
    }

    // ---- 已出場 ----

    private LinearLayout closed(Trade t, Page p) {
        LinearLayout c = Ui.column(this), head = Ui.row(this);
        c.setPadding(0, Ui.dp(this, 4), Ui.dp(this, 14), Ui.dp(this, 12));
        head.addView(Ui.heading(this, Words.base(t.symbol) + "　" + LedgerWords.kind(t)),
                new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        TextView note = Ui.link(this, "備註", () -> startActivity(TradeActivity.on(this, TradeActivity.NOTE, t.id)));
        note.setContentDescription(Words.base(t.symbol) + " 備註");
        note.setPadding(Ui.dp(this, 8), 0, 0, 0);
        note.setGravity(android.view.Gravity.CENTER_VERTICAL | android.view.Gravity.END);
        head.addView(note);
        c.addView(head);
        c.addView(LedgerUi.result(this, LedgerWords.result(t, t.exit), t.pnl().signum()));
        c.addView(Ui.note(this, "進場 " + price(t.entry) + "　" + LedgerWords.when(t.openedAt, p.now, zone)), Ui.gap(this, 4));
        c.addView(Ui.note(this, "出場 " + price(t.exit) + "　" + LedgerWords.when(t.closedAt, p.now, zone)));
        c.addView(Ui.note(this, LedgerWords.exitReason(t.exitReason) + "・數量 " + t.qty.toPlainString()));
        if (t.currentStop() != null) {
            c.addView(Ui.note(this, "止損 " + price(t.initialStop())
                    + (t.stops.size() > 1 ? " → " + price(t.currentStop()) + "（移了 " + (t.stops.size() - 1) + " 次）" : "")
                    + "・風險 " + Words.percent(t.risk)));
        }
        extras(c, t, p);
        return c;
    }
}
