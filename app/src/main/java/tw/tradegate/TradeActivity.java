package tw.tradegate;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.text.InputType;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import tw.tradegate.core.Keep;
import tw.tradegate.core.board.Board;
import tw.tradegate.core.board.StopAdvice;
import tw.tradegate.core.board.Words;
import tw.tradegate.core.ledger.Amounts;
import tw.tradegate.core.ledger.Ledger;
import tw.tradegate.core.ledger.LedgerException;
import tw.tradegate.core.ledger.LedgerWords;
import tw.tradegate.core.ledger.Trade;
import tw.tradegate.core.ledger.TradeForm;
import tw.tradegate.core.ledger.TradeForm.Field;
import tw.tradegate.rules.Allocator;
import tw.tradegate.rules.CoinCheck;
import tw.tradegate.rules.Direction;
import tw.tradegate.rules.Filters;
import tw.tradegate.rules.Gate;
import tw.tradegate.rules.Sizing;
import tw.tradegate.rules.Strategy;

import java.math.BigDecimal;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 記一筆、移動止損、出場、改備註。都是整頁而不是對話框，旋轉畫面時打好的字才不會不見。
 *
 * 存檔分兩步：第一次按先說會發生什麼（違規、賺賠），再按一次才寫入。沒有要提醒的就直接寫入。
 */
public class TradeActivity extends BaseActivity {
    static final String MOVE = "move", CLOSE = "close", NOTE = "note";
    /** 從還沒賣掉的長期打開備註：那一頁還能改怎麼抱。 */
    static final String KEEPING = "keeping";
    private static final String OPEN = "open", MODE = "mode", ID = "id", SYMBOL = "symbol", STRATEGY = "strategy";
    private static final Strategy[] STRATEGIES = {Strategy.MID, Strategy.SHORT, Strategy.LONG_TERM};
    private static final Trade.ExitReason[] REASONS = {Trade.ExitReason.STOP_HIT, Trade.ExitReason.STOP_PASSED,
            Trade.ExitReason.TARGET, Trade.ExitReason.MANUAL, Trade.ExitReason.REBALANCE};
    /** 已經存好的表單；存到一半旋轉畫面，再按一次也不會變兩筆。 */
    private static final Set<String> SAVED = new HashSet<>();

    /** 記一筆新的，帶入這個幣今天的計畫。沒有訊號也能開這一頁，會提醒這樣是違規。 */
    static Intent newTrade(Context c, String symbol, Strategy s) {
        return new Intent(c, TradeActivity.class).putExtra(SYMBOL, symbol).putExtra(STRATEGY, s.name());
    }

    /** 對已有的一筆做 MOVE、CLOSE 或 NOTE。 */
    static Intent on(Context c, String mode, String id) {
        return new Intent(c, TradeActivity.class).putExtra(MODE, mode).putExtra(ID, id);
    }

    /** 背景讀好、畫表單要用的東西。 */
    private static final class Around {
        String error;
        List<String> coins = new ArrayList<>();
        final Map<String, Board.Row> rows = new HashMap<>();
        final Map<String, Double> prices = new HashMap<>();
        /** 長期現貨用買進價算的帳戶；補記以前的單時用。 */
        Allocator.Account past;
        Allocator.Account account;
        TradeForm fresh;
        Trade trade;
        StopAdvice advice;
        /** 這個幣還沒賣掉的長期有幾筆。 */
        int lots;
    }

    /** 按下存檔的結果。 */
    private static final class Outcome {
        Map<Field, String> errors = new HashMap<>();
        String problem, ask;
        boolean saved;
        Trade trade;
    }

    private final ZoneId zone = ZoneId.systemDefault();
    private String mode = OPEN;
    private Around around;
    /** 只有「記一筆」用。 */
    private TradeForm form;
    /** 移動止損、出場、備註用。price 是 null 表示還沒帶入。 */
    private String price, note, part;
    private Long at;
    private Trade.ExitReason reason;
    /** 長期改成自己長抱或照規則；null 是還沒動。all 是這個幣的長期全部一起改。 */
    private Keep keep;
    private boolean all;
    /** 這一頁的出場只能記一次；可以只賣一部分，重複記不會被帳本擋下。 */
    private String token = java.util.UUID.randomUUID().toString();
    /** 存好之後要提醒的話；還沒存是 null。 */
    private String done;

    private Map<Field, String> errors = new HashMap<>();
    /** 已經給使用者看過、等他再按一次的提醒。 */
    private String asked, problem;
    /** 同一個幣同時有訊號空單和避險空單，掛止損時要小心。 */
    private boolean saving, sameContract;
    private LinearLayout footer;
    private TextView sizeHint, riskHint;

    @Override
    protected Class<?> section() {
        return LedgerActivity.class;
    }

    @Override
    protected String title() {
        return mode.equals(MOVE) ? "移動止損" : mode.equals(CLOSE) ? "記錄出場" : mode.equals(NOTE) ? getIntent().getBooleanExtra(KEEPING, false) ? "修改長期現貨" : "備註" : "記一筆模擬單";
    }

    @Override
    @SuppressWarnings({"unchecked", "deprecation"})
    protected void onCreate(Bundle state) {
        String m = getIntent().getStringExtra(MODE);
        if (m != null) mode = m;
        if (state != null) {
            Map<String, String> f = (Map<String, String>) state.getSerializable("form");
            if (f != null) form = TradeForm.restore(f);
            price = state.getString("price");
            note = state.getString("note");
            part = state.getString("part");
            at = state.containsKey("at") ? state.getLong("at") : null;
            reason = state.containsKey("reason") ? Trade.ExitReason.valueOf(state.getString("reason")) : null;
            keep = state.containsKey("keep") ? Keep.valueOf(state.getString("keep")) : null;
            all = state.getBoolean("all");
            done = state.getString("done");
            sameContract = state.getBoolean("same");
            token = state.getString("token", token);
        }
        super.onCreate(state);
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        if (form != null) out.putSerializable("form", form.save());
        out.putString("price", price);
        out.putString("note", note);
        out.putString("part", part);
        if (at != null) out.putLong("at", at);
        if (reason != null) out.putString("reason", reason.name());
        if (keep != null) out.putString("keep", keep.name());
        out.putBoolean("all", all);
        out.putString("done", done);
        out.putBoolean("same", sameContract);
        out.putString("token", token);
    }

    /** 正在打字，背景更新不重組這頁。 */
    @Override
    protected void onDataChanged() {
    }

    @Override
    protected void build() {
        if (done != null) {
            showDone();
            return;
        }
        content.addView(Ui.note(this, "讀取中…"), Ui.gap(this, 8));
        App app = App.get(this);
        String id = getIntent().getStringExtra(ID);
        load(() -> read(app, id), a -> {
            around = a;
            if (a.error == null) fill();
            show();
        });
    }

    private Around read(App app, String id) {
        Around a = new Around();
        try {
            Ledger l = app.ledger();
            Board b = app.board();
            a.coins = app.watchlist().symbols();
            for (Board.Row r : b.rows) {
                a.rows.put(r.symbol(), r);
                if (r.coin.price.value != null) a.prices.put(r.symbol(), r.coin.price.value);
                for (StopAdvice s : r.stops) if (s.holding.id.equals(id)) a.advice = s;
            }
            a.account = l.account(null, a.prices);
            a.past = l.account(null, Map.of());
            if (id != null) {
                a.trade = l.trade(id);
                if (a.trade == null) a.error = LedgerWords.error(LedgerException.Code.NOT_FOUND);
                else for (Trade t : l.trades()) {
                    if (t.isOpen() && t.strategy == Strategy.LONG_TERM && t.symbol.equals(a.trade.symbol)) a.lots++;
                }
            } else {
                String symbol = getIntent().getStringExtra(SYMBOL), s = getIntent().getStringExtra(STRATEGY);
                Strategy st = s == null ? Strategy.MID : Strategy.valueOf(s);
                Board.Row row = a.rows.get(symbol);
                a.fresh = row == null ? TradeForm.manual(app.settings) : TradeForm.from(row, st, app.settings);
                a.fresh.strategy = st;
                if (row == null && symbol != null) a.fresh.symbol = symbol;
            }
        } catch (LedgerException e) {
            a.error = LedgerWords.error(e.code);
        } catch (RuntimeException e) {
            android.util.Log.w("trade-gate", "trade page", e);
            a.error = "讀不到帳本檔案。請重開 App 再試一次";
        }
        return a;
    }

    /** 第一次打開才帶入預設值；旋轉回來的不動。 */
    private void fill() {
        if (mode.equals(OPEN)) {
            if (form == null) form = around.fresh;
            return;
        }
        if (note == null) note = around.trade.note;
        StopAdvice a = around.advice;
        StopAdvice.Action action = a == null ? null : a.action;
        if (part == null) part = Amounts.plain(around.trade.qty);
        if (reason == null) {
            reason = action == StopAdvice.Action.MAYBE_HIT ? Trade.ExitReason.STOP_HIT
                    : action == StopAdvice.Action.EXIT_NOW ? Trade.ExitReason.STOP_PASSED
                    : around.trade.currentStop() == null ? Trade.ExitReason.REBALANCE : Trade.ExitReason.MANUAL;
        }
        if (price == null) {
            boolean move = mode.equals(MOVE) && action == StopAdvice.Action.MOVE;
            boolean hit = mode.equals(CLOSE) && action == StopAdvice.Action.MAYBE_HIT;
            // 帶入的數字和「今天把止損移到 X」看到的一樣
            price = move || hit ? Words.price(a.to) : "";
        }
    }

    // ---- 畫面 ----

    private void show() {
        content.removeAllViews();
        sizeHint = riskHint = null;
        if (around.error != null) {
            content.addView(Ui.warn(this, around.error), Ui.gap(this, 8));
            return;
        }
        if (mode.equals(OPEN)) showOpen();
        else showExisting();
        footer = Ui.column(this);
        content.addView(footer, Ui.gap(this, 16));
        showFooter();
    }

    private void showOpen() {
        LinearLayout c = Ui.card(this);
        content.addView(c, Ui.gap(this, 8));
        Board.Row row = around.rows.get(form.symbol);
        CoinCheck.Signal signal = row == null || form.longTerm() ? null : TradeForm.plan(row, form.strategy).signal;
        if (form.planned) {
            c.addView(Ui.heading(this, Words.base(form.symbol) + "　" + Words.strategy(form.strategy) + Words.direction(form.direction)));
            c.addView(Ui.note(this, "照 " + LedgerWords.when(form.signalAt, App.get(this).clock.now(), zone) + " 收盤的訊號帶入，請改成實際的數字。"),
                    Ui.gap(this, 4));
            if (signal != null) {
                c.addView(Ui.body(this, "今天的判斷：" + Words.verdict(TradeForm.plan(row, form.strategy))), Ui.gap(this, 4));
                for (String s : Words.reasons(row, TradeForm.plan(row, form.strategy))) c.addView(Ui.bullet(Ui.note(this, s)));
            }
            LedgerUi.error(c, errors.get(Field.SYMBOL));
            c.addView(Ui.button(this, "改成自己填", false, () -> {
                form.planned = false;
                changed();
                show();
            }), Ui.gap(this, 10));
        } else {
            String[] coins = around.coins.stream().map(Words::base).toArray(String[]::new);
            LedgerUi.choice(c, "幣（只列觀察清單裡的）", form.symbol.isEmpty() ? "選一個" : Words.base(form.symbol), coins,
                    errors.get(Field.SYMBOL), i -> pick(() -> form.symbol = around.coins.get(i)));
            LedgerUi.choice(c, "策略", Words.strategy(form.strategy), names(STRATEGIES), null, i -> pick(() -> {
                form.strategy = STRATEGIES[i];
                if (form.longTerm()) form.direction = Direction.LONG;
            }));
            if (!form.longTerm()) {
                LedgerUi.choice(c, "方向", Words.direction(form.direction), new String[] {"做多", "做空"},
                        errors.get(Field.DIRECTION), i -> pick(() -> form.direction = i == 0 ? Direction.LONG : Direction.SHORT));
                boolean match = signal != null && signal.kind == CoinCheck.Kind.SIGNAL;
                c.addView(Ui.warn(this, match ? "這個幣今天有訊號。自己填的會當成沒有訊號。"
                        : "自己填的當成沒有訊號，會記成違規。"), Ui.gap(this, 10));
                if (match) {
                    c.addView(Ui.button(this, "帶入今天的訊號", false, () -> load(
                            () -> TradeForm.from(row, form.strategy, App.get(this).settings), f -> {
                                f.token = form.token;
                                f.note = form.note;
                                form = f;
                                changed();
                                show();
                            })), Ui.gap(this, 8));
                }
            } else {
                LedgerUi.error(c, errors.get(Field.DIRECTION));
                c.addView(Ui.note(this, "長期只買現貨，不設止損；每次買進記一筆。只有 BTC、ETH。"), Ui.gap(this, 10));
                keep(c, form.keep(), v -> form.keep = v);
            }
        }

        LinearLayout n = Ui.card(this);
        content.addView(n, Ui.gap(this, 10));
        number(n, "進場價（USDT）", form.entry, Field.ENTRY, s -> form.entry = s);
        if (!form.longTerm()) number(n, "止損價（USDT）", form.stop, Field.STOP, s -> form.stop = s);
        EditText qty = number(n, "數量", form.qty, Field.QTY, s -> form.qty = s);
        sizeHint = Ui.note(this, "");
        n.addView(sizeHint, Ui.gap(this, 4));
        if (!form.longTerm()) {
            n.addView(Ui.button(this, "帶入算出的數量", false, () -> {
                Sizing.Result r = size();
                if (r != null && !r.tooSmall) qty.setText(Amounts.plain(r.qty));
                else Toast.makeText(this, sizeHint.getText(), Toast.LENGTH_LONG).show();
            }), Ui.gap(this, 6));
        }
        number(n, "進場時的總資金（USDT）", form.equity, Field.EQUITY, s -> form.equity = s);
        if (!form.longTerm()) {
            number(n, "單筆風險 %（減半之前）", form.risk, Field.RISK, s -> form.risk = s);
            riskHint = Ui.note(this, "");
            n.addView(riskHint, Ui.gap(this, 2));
            number(n, "想要的盈虧比（2 到 5）", form.rewardRisk, Field.REWARD_RISK, s -> form.rewardRisk = s);
        }
        time(n, "進場時間", form.at, errors.get(Field.TIME), v -> form.at = v);
        LedgerUi.field(n, "備註（可不填）", form.note, false, null, s -> {
            form.note = s;
            changed();
        });
        if (!form.longTerm()) content.addView(remind(), Ui.gap(this, 10));
        hints();
    }

    private static final String[] KEEP = {"照長期規則", "自己長抱，可以買時提醒", "自己長抱，都不提醒"};

    /** 照規則還是自己長抱。 */
    private void keep(LinearLayout to, Keep now, java.util.function.Consumer<Keep> set) {
        LedgerUi.choice(to, "這筆怎麼抱", KEEP[now.ordinal()], KEEP, null, i -> pick(() -> set.accept(Keep.values()[i])));
        String alone = "跌再多也要自己決定；賣掉後的賺賠另外列，不算進長期成績。";
        to.addView(Ui.note(this, now == Keep.RULE ? "規則的目標變成 0% 時，會提醒你全部賣出。"
                : now == Keep.OWN_BUY ? "規則說要賣時，不會提醒你；低於目標時還是會說可以買。" + alone
                : "規則說要賣時，不會提醒你。這個幣的長期全部都選這個，連可以買也不說；之後新買的要再選一次。" + alone), Ui.gap(this, 4));
    }

    /** 備註頁這筆，可不可以改怎麼抱：還沒賣掉的長期才行。 */
    private boolean keepable() {
        return around.trade != null && around.trade.isOpen() && around.trade.strategy == Strategy.LONG_TERM;
    }

    private static String[] names(Strategy[] all) {
        String[] out = new String[all.length];
        for (int i = 0; i < all.length; i++) out[i] = Words.strategy(all[i]);
        return out;
    }

    private void pick(Runnable set) {
        set.run();
        errors.clear();
        changed();
        show();
    }

    private EditText number(LinearLayout to, String label, String value, Field f, java.util.function.Consumer<String> set) {
        return LedgerUi.field(to, label, value, true, errors.get(f), s -> {
            set.accept(s);
            changed();
        });
    }

    private Sizing.Result size() {
        Board.Row row = around.rows.get(form.symbol);
        Filters f = row == null ? null : form.filters(row.coin);
        return form.size(f, Ledger.pricesAt(around.prices, when(form.at), App.get(this).clock.now()) == around.prices ? around.account : around.past, when(form.at));
    }

    private long when(Long v) {
        return v == null ? App.get(this).clock.now() : v;
    }

    /** 跟著輸入即時更新的兩句話。 */
    private void hints() {
        if (sizeHint == null) return;
        String amount = "";
        try {
            BigDecimal e = Amounts.parse(form.entry), q = Amounts.parse(form.qty);
            if (e != null && q != null) amount = "金額約 " + Words.usdt(e.multiply(q).doubleValue()) + " USDT。";
        } catch (NumberFormatException ignored) {
            // 還在打字；按存檔時會說哪一格不對
        }
        if (form.longTerm()) {
            sizeHint.setText(amount);
            return;
        }
        Sizing.Result r = size();
        sizeHint.setText(amount + (r == null ? "填好價格、止損、總資金和風險，才能算數量。"
                : r.tooSmall ? "照這些數字算：資金不足，跳過。至少要 " + Words.usdt(r.requiredCapital) + " USDT。"
                : "照這些數字算：" + Amounts.plain(r.qty) + "，碰到止損約虧 " + Words.usdt(r.lossAtStop) + " USDT。"));
        // 從長期切過來時，畫面還沒重畫，沒有這一格
        if (riskHint != null) riskHint.setText(form.gateAt(when(form.at)) == Gate.Decision.HALF ? "今天減半，實際用這個數字的一半。" : "中期最多 2%，短期最多 1%。");
    }

    private void showExisting() {
        Trade t = around.trade;
        LinearLayout c = Ui.card(this);
        content.addView(c, Ui.gap(this, 8));
        c.addView(Ui.heading(this, Words.base(t.symbol) + "　" + LedgerWords.kind(t)));
        if (mode.equals(NOTE)) {
            if (keepable()) {
                c.addView(Ui.note(this, "進場 " + Words.price(t.entry.doubleValue()) + "・" + Amounts.plain(t.qty) + " 顆・"
                        + LedgerWords.when(t.openedAt, App.get(this).clock.now(), zone)), Ui.gap(this, 4));
                keep(c, keep == null ? t.keep : keep, v -> keep = v);
                if (around.lots > 1 && keep != null) {
                    String[] which = {"只有這一筆", Words.base(t.symbol) + " 的長期全部（" + around.lots + " 筆）"};
                    LedgerUi.choice(c, "要改哪些", which[all ? 1 : 0], which, null, i -> pick(() -> all = i == 1));
                }
            }
            EditText e = LedgerUi.field(c, "備註", note, false, null, s -> note = s);
            e.setSingleLine(false);
            e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
            e.setMinLines(3);
            return;
        }
        Board.Row row = around.rows.get(t.symbol);
        if (around.advice != null) c.addView(Ui.body(this, Face.stopWords(around.advice, row, false)), Ui.gap(this, 4));
        c.addView(Ui.pair(this, "進場價", Words.price(t.entry.doubleValue())), Ui.gap(this, 6));
        if (t.currentStop() != null) c.addView(Ui.pair(this, "現在的止損", Words.price(t.currentStop().doubleValue())));
        boolean move = mode.equals(MOVE);
        number(c, move ? "新的止損價（USDT）" : "出場價（USDT）", price, move ? Field.STOP : Field.ENTRY, s -> price = s);
        if (!move && t.strategy == Strategy.LONG_TERM) number(c, "這次賣幾顆（全部是 " + Amounts.plain(t.qty) + "）", part, Field.QTY, s -> part = s);
        if (!move) {
            String[] names = new String[REASONS.length];
            for (int i = 0; i < names.length; i++) names[i] = LedgerWords.exitReason(REASONS[i]);
            LedgerUi.choice(c, "為什麼出場", LedgerWords.exitReason(reason), names, null, i -> pick(() -> reason = REASONS[i]));
        }
        time(c, move ? "移動的時間" : "出場時間", at, errors.get(Field.TIME), v -> at = v);
        if (move) content.addView(remind(), Ui.gap(this, 10));
    }

    private LinearLayout remind() {
        LinearLayout c = Ui.card(this);
        c.addView(Ui.warn(this, LedgerWords.PUT_ON_EXCHANGE));
        return c;
    }

    // ---- 時間 ----

    private void time(LinearLayout to, String label, Long value, String error, java.util.function.Consumer<Long> set) {
        LedgerUi.time(this, to, label, value, error, v -> pick(() -> set.accept(v)));
    }

    // ---- 存檔 ----

    /** 內容改了，之前看過的提醒就不算。 */
    private void changed() {
        if (asked != null || problem != null) {
            asked = problem = null;
            showFooter();
        }
        hints();
    }

    private void showFooter() {
        if (footer == null) return;
        footer.removeAllViews();
        if (problem != null) footer.addView(Ui.warn(this, "⚠ " + problem), Ui.gap(this, 0));
        // 出場的賺賠是結果，不是警告
        if (asked != null && mode.equals(CLOSE)) LedgerUi.asked(footer, asked);
        else if (asked != null) footer.addView(Ui.warn(this, asked), Ui.gap(this, 0));
        String name = saving ? "儲存中…" : asked == null ? (mode.equals(CLOSE) ? "看結果" : "記下來")
                : mode.equals(CLOSE) ? "確定出場" : "照樣記下來";
        footer.addView(Ui.button(this, name, true, this::save), Ui.gap(this, 10));
        footer.addView(Ui.button(this, "取消", false, this::finish), Ui.gap(this, 8));
    }

    void save() {
        if (saving || footer == null) return;
        saving = true;
        showFooter();
        App app = App.get(this);
        String seen = asked;
        // 複製一份，存的過程中畫面上再打字也不影響
        TradeForm copy = form == null ? null : TradeForm.restore(form.save());
        String p = price, n = note, size = part, id = getIntent().getStringExtra(ID);
        Long time = at;
        Trade.ExitReason why = reason;
        Keep hold = keep;
        boolean every = all;
        load(() -> {
            Outcome o = new Outcome();
            o.problem = LedgerUi.attempt(() -> {
                if (copy != null) open(app, copy, seen, o);
                else synchronized (SAVED) {
                    if (mode.equals(CLOSE) && SAVED.contains(token)) o.saved = true;
                    else edit(app, id, p, size, n, time, why, hold, every, seen, o);
                }
            });
            if (o.saved) LedgerUi.redraw(this);
            return o;
        }, this::finished);
    }

    private void open(App app, TradeForm f, String seen, Outcome o) {
        synchronized (SAVED) {
            if (SAVED.contains(f.token)) {
                o.saved = true;
                return;
            }
            Board.Row row = around.rows.get(f.symbol);
            Ledger l = app.ledger();
            TradeForm.Checked c = f.check(app.clock.now(), app.watchlist().symbols(), row == null ? null : f.filters(row.coin), l.account(null, Ledger.pricesAt(around.prices, f.at == null ? app.clock.now() : f.at, app.clock.now())));
            o.errors = c.errors;
            if (c.request == null) return;
            c.request.prices = around.prices;
            o.ask = LedgerWords.warning(l.previewOpen(c.request).violations);
            if (o.ask != null && !o.ask.equals(seen)) return;
            o.trade = l.open(c.request);
            SAVED.add(f.token);
            o.saved = true;
        }
    }

    private void edit(App app, String id, String text, String size, String newNote, Long time, Trade.ExitReason why, Keep keep, boolean every, String seen, Outcome o) {
        Ledger l = app.ledger();
        if (mode.equals(NOTE)) {
            o.trade = l.describe(id, newNote.trim(), keep, every);
            o.saved = true;
            return;
        }
        boolean move = mode.equals(MOVE);
        String bad = LedgerWords.numberProblem(text);
        if (bad != null) {
            o.errors.put(move ? Field.STOP : Field.ENTRY, bad);
            return;
        }
        BigDecimal v = Amounts.parse(text), some = null;
        Trade held = l.trade(id);
        if (!move && held != null && held.strategy == Strategy.LONG_TERM) {
            bad = LedgerWords.numberProblem(size);
            if (bad == null && Amounts.parse(size).compareTo(held.qty) > 0) bad = "比手上的多，最多 " + Amounts.plain(held.qty);
            if (bad != null) {
                o.errors.put(Field.QTY, bad);
                return;
            }
            some = Amounts.parse(size);
        }
        long when = time == null ? app.clock.now() : time;
        Trade t = l.trade(id);
        if (t != null && t.isOpen()) {
            o.ask = move ? (t.widens(v) ? "這次會記成違規：止損往不利的方向移" : null)
                    : "以 " + Words.price(v.doubleValue()) + " 出場：" + (some == null ? LedgerWords.result(t, v)
                    : LedgerWords.money(t.pnlAt(v).multiply(some).divide(t.qty, java.math.MathContext.DECIMAL64)))
                    + "。記下去就不能改。" + (some == null ? "" : HedgeText.selling(l.exposure(t.symbol), some));
            if (o.ask != null && !o.ask.equals(seen)) return;
        }
        if (move) {
            o.trade = l.moveStop(id, v, when);
        } else {
            o.trade = l.close(id, some, v, when, why);
            SAVED.add(token);
        }
        o.saved = true;
    }

    private void finished(Outcome o) {
        saving = false;
        errors = o.errors;
        problem = o.problem != null ? o.problem : errors.isEmpty() ? null : "上面有欄位要改";
        asked = problem == null ? o.ask : null;
        if (!o.saved) {
            show();
            return;
        }
        Board.Row row = o.trade == null ? null : around.rows.get(o.trade.symbol);
        sameContract = row != null && row.hedge != null && row.hedge.has(tw.tradegate.core.ledger.Hedge.Kind.USDT) && o.trade.market == tw.tradegate.rules.Market.FUTURES;
        // 有止損的單，存好後再提醒一次去交易所掛單
        if ((mode.equals(OPEN) || mode.equals(MOVE)) && o.trade != null && o.trade.currentStop() != null) {
            done = "已記下。" + Words.base(o.trade.symbol) + " 的止損是 " + Words.price(o.trade.currentStop().doubleValue()) + "。";
            showDone();
        } else {
            finish();
        }
    }

    private void showDone() {
        content.removeAllViews();
        LinearLayout c = Ui.card(this);
        c.addView(Ui.heading(this, done));
        if (sameContract) c.addView(Ui.warn(this, HedgeText.SAME_POSITION), Ui.gap(this, 8));
        c.addView(Ui.body(this, mode.equals(MOVE) ? "如果你真的有單，現在去交易所把止損單改成同一個價格。"
                : "如果你真的下了單，現在去交易所把止損單掛上。"), Ui.gap(this, 8));
        c.addView(Ui.button(this, "完成", true, this::finish), Ui.gap(this, 12));
        content.addView(c, Ui.gap(this, 8));
    }
}
