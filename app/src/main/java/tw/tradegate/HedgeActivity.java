package tw.tradegate;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.widget.EditText;
import android.widget.LinearLayout;

import tw.tradegate.core.board.Board;
import tw.tradegate.core.board.Words;
import tw.tradegate.core.ledger.Amounts;
import tw.tradegate.core.ledger.Exposure;
import tw.tradegate.core.ledger.Hedge;
import tw.tradegate.core.ledger.HedgeRequest;
import tw.tradegate.core.ledger.Ledger;
import tw.tradegate.core.ledger.LedgerException;
import tw.tradegate.core.ledger.LedgerWords;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 記一筆避險空單、修改、平倉。和 TradeActivity 一樣分兩步：先說會變怎樣，再按一次才寫入。
 * 和「記一筆」分開：避險不問止損、風險和盈虧比，混在同一張表單會讓人以為是照訊號開單。
 */
public class HedgeActivity extends BaseActivity {
    private static final String OPEN = "open", EDIT = "edit", CLOSE = "close", MODE = "mode", ID = "id", SYMBOL = "symbol";
    private static final String KIND = "kind", ENTRY = "entry", SIZE = "size", MARGIN = "margin", ABOVE = "above", AT = "at",
            NOTE = "note", FUNDING = "funding", PAID = "paid", DEAD = "dead", TOKEN = "token";
    /** 已經存好的表單；存到一半旋轉畫面，再按一次也不會變兩筆。 */
    private static final Set<String> SAVED = new HashSet<>();

    static Intent open(Context c, String symbol) {
        return new Intent(c, HedgeActivity.class).putExtra(SYMBOL, symbol);
    }

    static Intent edit(Context c, String id) {
        return new Intent(c, HedgeActivity.class).putExtra(MODE, EDIT).putExtra(ID, id);
    }

    static Intent close(Context c, String id) {
        return new Intent(c, HedgeActivity.class).putExtra(MODE, CLOSE).putExtra(ID, id);
    }

    private static final class Around {
        String error;
        Exposure now;
        Hedge hedge;
        Double price;
        long priceAt;
        BigDecimal funding;
        boolean partly;
    }

    private static final class Outcome {
        final Map<String, String> errors = new HashMap<>();
        String problem, ask;
        boolean saved;
    }

    private String mode = OPEN;
    private Around around;
    /** 打在格子裡的字；null 是還沒帶入預設值。 */
    private HashMap<String, String> form;
    private Map<String, String> errors = new HashMap<>();
    private String asked, problem;
    private boolean saving;
    private LinearLayout footer, result;

    @Override
    protected Class<?> section() {
        return LedgerActivity.class;
    }

    @Override
    protected String title() {
        return mode.equals(EDIT) ? "修改避險空單" : mode.equals(CLOSE) ? "平掉避險空單" : "記一筆避險空單";
    }

    @Override
    @SuppressWarnings({"unchecked", "deprecation"})
    protected void onCreate(Bundle state) {
        String m = getIntent().getStringExtra(MODE);
        if (m != null) mode = m;
        if (state != null) form = (HashMap<String, String>) state.getSerializable("form");
        super.onCreate(state);
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        if (form != null) out.putSerializable("form", form);
    }

    /** 正在打字，背景更新不重組這頁。 */
    @Override
    protected void onDataChanged() {
    }

    @Override
    protected void build() {
        content.addView(Ui.note(this, "讀取中…"), Ui.gap(this, 8));
        App app = App.get(this);
        String id = getIntent().getStringExtra(ID), symbol = getIntent().getStringExtra(SYMBOL);
        load(() -> read(app, id, symbol), a -> {
            around = a;
            if (a.error == null && form == null) fill();
            show();
        });
    }

    private static Around read(App app, String id, String symbol) {
        Around a = new Around();
        a.error = LedgerUi.attempt(() -> {
            Ledger l = app.ledger();
            if (id != null) {
                a.hedge = l.hedge(id);
                if (a.hedge == null) return;
                a.funding = l.fundingTotal(id);
                a.partly = l.partlyClosed(id);
            }
            String s = a.hedge == null ? symbol : a.hedge.symbol;
            a.now = l.exposure(s);
            for (Board.Row r : app.board().rows) if (r.symbol().equals(s)) {
                a.price = r.coin.price.value;
                a.priceAt = r.coin.price.fetchedAt;
            }
        });
        if (a.error == null && a.now == null) a.error = LedgerWords.error(LedgerException.Code.NOT_FOUND);
        return a;
    }

    private void fill() {
        form = new HashMap<>();
        form.put(TOKEN, UUID.randomUUID().toString());
        Hedge h = around.hedge;
        String price = around.price == null ? "" : Amounts.plain(around.price);
        form.put(KIND, (h == null ? Hedge.Kind.COIN : h.kind).name());
        form.put(NOTE, h == null ? "" : h.note);
        form.put(ENTRY, mode.equals(OPEN) ? price : mode.equals(EDIT) ? HedgeText.entry(h) : "");
        form.put(SIZE, h == null ? "" : Amounts.plain(h.size));
        form.put(MARGIN, h == null ? "" : Amounts.plain(h.margin));
        form.put(ABOVE, h == null || h.closeAbove == null ? "" : Amounts.plain(h.closeAbove));
        form.put(FUNDING, h == null || around.funding.signum() == 0 ? "" : Amounts.plain(around.funding.abs()));
        if (h != null && around.funding.signum() < 0) form.put(PAID, "1");
    }

    private Hedge.Kind kind() {
        return Hedge.Kind.valueOf(form.get(KIND));
    }

    // ---- 畫面 ----

    private void show() {
        content.removeAllViews();
        result = null;
        if (around.error != null) {
            content.addView(Ui.warn(this, around.error), Ui.gap(this, 8));
            return;
        }
        LinearLayout c = Ui.card(this);
        content.addView(c, Ui.gap(this, 8));
        c.addView(Ui.heading(this, Words.base(around.now.symbol) + "　避險空單"));
        if (mode.equals(OPEN)) showOpen(c);
        else if (mode.equals(EDIT)) showEdit(c);
        else showClose(c);
        footer = Ui.column(this);
        content.addView(footer, Ui.gap(this, 16));
        showFooter();
    }

    private void showOpen(LinearLayout c) {
        Exposure e = around.now;
        c.addView(Ui.body(this, "帳本裡有長期現貨 " + Words.coins(e.spot) + " 顆"
                + (e.hedged.signum() == 0 ? "，還沒有避險。" : "，已避險 " + Words.coins(e.hedged) + " 顆。")), Ui.gap(this, 4));
        c.addView(Ui.note(this, HedgeText.WHAT), Ui.gap(this, 4));
        boolean coin = kind() == Hedge.Kind.COIN;
        Hedge.Kind[] kinds = {Hedge.Kind.COIN, Hedge.Kind.USDT};
        LedgerUi.choice(c, "用什麼當保證金", HedgeText.kind(kind()), new String[] {HedgeText.kind(kinds[0]), HedgeText.kind(kinds[1])}, null, i -> {
            if (kinds[i] == kind()) return;
            form.put(KIND, kinds[i].name());
            form.put(SIZE, "");
            form.put(MARGIN, "");
            again();
        });
        c.addView(Ui.note(this, coin ? "拿手上的幣押著開空。跌了幣變多、漲了幣變少；押的就是你的現貨，不用另外準備 USDT。"
                : "拿 USDT 押著開空，現貨不用動。漲的時候要賠 USDT，賺在現貨上的不能拿來補。"), Ui.gap(this, 4));

        LinearLayout n = Ui.card(this);
        content.addView(n, Ui.gap(this, 10));
        number(n, "進場價（美元）", ENTRY);
        EditText size = number(n, coin ? "開幾張空單（一張 " + Hedge.face(e.symbol) + " 美元）" : "空幾顆", SIZE);
        n.addView(LedgerUi.buttons(this, Ui.button(this, e.hedged.signum() == 0 ? "避險一半" : "剩下的一半", false, () -> part(size, "0.5")),
                Ui.button(this, e.hedged.signum() == 0 ? "避險全部" : "剩下的全部", false, () -> part(size, "1"))), Ui.gap(this, 6));
        boolean more = joins();
        number(n, more ? (coin ? "這次加押幾顆幣（沒加就不填）" : "這次加押多少 USDT（沒加就不填）") : coin ? "押幾顆幣" : "押多少 USDT", MARGIN);
        BigDecimal put = BigDecimal.ZERO;
        for (Hedge h : e.hedges) if (h.kind == kind()) put = h.margin;
        String unit = coin ? " 顆" : " USDT";
        n.addView(Ui.note(this, more ? "已經押 " + Words.coins(put) + unit + "。同一種合約在交易所是同一個倉位，這次會併進去，均價和保證金合起來算。"
                : (coin ? "押得和避險的顆數一樣多，漲多少都不會強平。" : "押得越少，越早被強平。")
                + "全倉請填合約帳戶裡" + (coin ? "這個幣" : " USDT ") + "的總數，但帳戶裡的其他單也會用到它，強平價會不準。"), Ui.gap(this, 2));
        number(n, "漲到多少就收掉（可不填）", ABOVE);
        time(n, "進場時間");
        text(n, "備註（可不填）", NOTE);

        LinearLayout r = Ui.card(this);
        content.addView(r, Ui.gap(this, 10));
        r.addView(Ui.heading(this, "開下去會變怎樣"));
        price(r);
        result = Ui.column(this);
        r.addView(result, Ui.gap(this, 4));
        preview();
    }

    /** 帶入還沒避險的現貨的一半或全部。幣本位往下取整張。 */
    private void part(EditText to, String share) {
        BigDecimal left = around.now.spot.subtract(around.now.hedged).max(BigDecimal.ZERO).multiply(new BigDecimal(share));
        BigDecimal entry = parse(ENTRY);
        if (kind() == Hedge.Kind.COIN) {
            left = entry == null ? BigDecimal.ZERO
                    : left.multiply(entry).divide(Hedge.face(around.now.symbol), 0, RoundingMode.DOWN);
        }
        if (left.signum() > 0) to.setText(Amounts.plain(left.round(new MathContext(12, RoundingMode.DOWN))));
        else android.widget.Toast.makeText(this, entry == null ? "請先填進場價"
                : around.now.spot.compareTo(around.now.hedged) > 0 ? "剩下的現貨不到一張，幣本位開不了" : "沒有還沒避險的現貨", android.widget.Toast.LENGTH_LONG).show();
    }

    private void showEdit(LinearLayout c) {
        describe(c);
        boolean coin = around.hedge.kind == Hedge.Kind.COIN;
        number(c, "進場均價（美元）", ENTRY);
        number(c, coin ? "空單共幾張" : "空單共幾顆", SIZE);
        c.addView(Ui.note(this, "打錯了，或和交易所顯示的不一樣，就改成交易所的數字。真的平倉不要改這裡，請按「平倉」。"), Ui.gap(this, 2));
        number(c, "現在總共押" + (coin ? "幾顆幣" : "多少 USDT"), MARGIN);
        c.addView(Ui.note(this, "補過保證金就改成補完的總數，強平價會重算。"), Ui.gap(this, 2));
        number(c, "漲到多少就收掉（可不填）", ABOVE);
        String[] ways = {"收到", "付出"};
        LedgerUi.choice(c, "到目前為止的資金費", form.containsKey(PAID) ? ways[1] : ways[0], ways, null, i -> {
            if (i == 1) form.put(PAID, "1");
            else form.remove(PAID);
            again();
        });
        number(c, "累計多少" + (around.hedge.kind == Hedge.Kind.COIN ? "顆幣" : " USDT") + "（可不填）", FUNDING);
        c.addView(Ui.note(this, "App 不會自己算。到交易所的資金費紀錄，看這筆從 " + LedgerWords.when(around.hedge.openedAt, App.get(this).clock.now(), java.time.ZoneId.systemDefault()) + " 開倉到現在的合計，抄過來。"
                + (around.partly ? "已經平掉的部分也包含在內，不用自己扣。" : "") + "逐倉的資金費會從保證金扣：上面的保證金也要改成交易所現在的數字，強平價才準。"), Ui.gap(this, 2));
        text(c, "備註（可不填）", NOTE);
        c.addView(Ui.link(this, "整筆刪掉", () -> new android.app.AlertDialog.Builder(this)
                .setTitle("刪掉這筆避險空單？")
                .setMessage("會連加開之前的一起刪。只是數字打錯，改上面的數量和均價就好。真的平倉請按「平倉」，賺賠才會留下來。刪掉就找不回來。之後匯入刪除前的備份，這筆可能會再出現，請不要重複記。"
                        + (around.partly ? "已經平掉的部分會留著；重記之後，資金費只填還沒平的部分。" : ""))
                .setPositiveButton("刪掉", (d, w) -> delete())
                .setNegativeButton("取消", null).show()), Ui.gap(this, 10));
    }

    private void showClose(LinearLayout c) {
        describe(c);
        c.addView(Ui.note(this, "資金費：" + HedgeText.funding(around.hedge, around.funding) + "。要改，請先回去按「修改」。"), Ui.gap(this, 4));
        boolean coin = around.hedge.kind == Hedge.Kind.COIN;
        number(c, (coin ? "這次平幾張" : "這次平幾顆") + "（全部是 " + Amounts.plain(around.hedge.size) + "）", SIZE);
        String[] how = {"自己平倉", "被交易所強平"};
        LedgerUi.choice(c, "怎麼結束的", form.containsKey(DEAD) ? how[1] : how[0], how, null, i -> {
            if (i == 1) form.put(DEAD, "1");
            else form.remove(DEAD);
            again();
        });
        number(c, form.containsKey(DEAD) ? "強平時的價格（美元）" : "平倉價（美元）", ENTRY);
        time(c, "平倉時間");
    }

    private void price(LinearLayout to) {
        HedgeText.Line p = HedgeText.price(around.price, around.priceAt, App.get(this).clock.now(), java.time.ZoneId.systemDefault());
        to.addView(p.warn() ? Ui.warn(this, p.text()) : Ui.note(this, p.text()), Ui.gap(this, 4));
    }

    private void describe(LinearLayout c) {
        Hedge h = around.hedge;
        c.addView(Ui.pair(this, "種類", h.kind == Hedge.Kind.COIN ? "幣本位" : "USDT 本位"), Ui.gap(this, 6));
        c.addView(Ui.pair(this, "數量", HedgeText.size(h)));
        c.addView(Ui.pair(this, "進場價", Words.price(h.entry.doubleValue())));
        c.addView(Ui.pair(this, "保證金", HedgeText.margin(h)));
        price(c);
    }

    /** 同一種合約已經有單，這次是加開。 */
    private boolean joins() {
        for (Hedge h : around.now.hedges) if (h.kind == kind()) return true;
        return false;
    }

    private EditText number(LinearLayout to, String label, String key) {
        return LedgerUi.field(to, label, form.get(key), true, errors.get(key), s -> put(key, s));
    }

    private void text(LinearLayout to, String label, String key) {
        LedgerUi.field(to, label, form.get(key), false, null, s -> put(key, s));
    }

    private void time(LinearLayout to, String label) {
        LedgerUi.time(this, to, label, at(form), errors.get(AT), v -> {
            if (v == null) form.remove(AT);
            else form.put(AT, v.toString());
            again();
        });
    }

    private static Long at(Map<String, String> f) {
        return f.containsKey(AT) ? Long.valueOf(f.get(AT)) : null;
    }

    private void put(String key, String s) {
        if (s.equals(form.put(key, s))) return;
        asked = problem = null;
        showFooter();
        preview();
    }

    private void again() {
        errors.clear();
        asked = problem = null;
        show();
    }

    private BigDecimal parse(String key) {
        try {
            return Amounts.parse(form.get(key));
        } catch (NumberFormatException e) {
            return null; // 還在打字；按存檔時會說哪一格不對
        }
    }

    private static BigDecimal from(Around a, HedgeRequest q) {
        return a.price == null ? q.entry : BigDecimal.valueOf(a.price);
    }

    private int previews;

    /** 跟著輸入更新「開下去會變怎樣」。要讀帳本，所以在背景算。 */
    private void preview() {
        if (result == null) return;
        int id = ++previews;
        HedgeRequest q = new HedgeRequest();
        q.symbol = around.now.symbol;
        q.kind = kind();
        q.entry = parse(ENTRY);
        q.size = parse(SIZE);
        q.margin = parse(MARGIN);
        boolean noMargin = q.margin == null && !(joins() && form.get(MARGIN).trim().isEmpty());
        q.closeAbove = parse(ABOVE);
        App app = App.get(this);
        q.openedAt = form.containsKey(AT) ? at(form) : app.clock.now();
        LinearLayout to = result;
        if (q.entry == null || q.size == null || noMargin) {
            to.removeAllViews();
            to.addView(Ui.note(this, "填好進場價、數量和保證金就會算。"));
            return;
        }
        Object[] got = new Object[1];
        load(() -> LedgerUi.attempt(() -> got[0] = app.ledger().previewHedge(q)), error -> {
            if (id != previews || to != result) return;
            to.removeAllViews();
            if (error != null) {
                to.addView(Ui.warn(this, error));
                return;
            }
            for (HedgeText.Line l : HedgeText.outcome((Exposure) got[0], q.kind, from(around, q), q.closeAbove == null)) {
                to.addView(l.warn() ? Ui.warn(this, l.text()) : Ui.body(this, l.text()), Ui.gap(this, 4));
            }
        });
    }

    // ---- 存檔 ----

    private void showFooter() {
        if (footer == null) return;
        footer.removeAllViews();
        if (problem != null) footer.addView(Ui.warn(this, "⚠ " + problem), Ui.gap(this, 0));
        if (asked != null) LedgerUi.asked(footer, asked);
        String name = saving ? "儲存中…" : asked == null ? (mode.equals(EDIT) ? "記下來" : "看結果")
                : mode.equals(CLOSE) ? "確定平倉" : "確定，記下來";
        footer.addView(Ui.button(this, name, true, this::save), Ui.gap(this, 10));
        footer.addView(Ui.button(this, "取消", false, this::finish), Ui.gap(this, 8));
    }

    void save() {
        if (saving || footer == null) return;
        saving = true;
        showFooter();
        App app = App.get(this);
        HashMap<String, String> f = new HashMap<>(form);
        String seen = asked, id = getIntent().getStringExtra(ID), symbol = around.now.symbol;
        load(() -> {
            Outcome o = new Outcome();
            o.problem = LedgerUi.attempt(() -> save(app, f, id, symbol, seen, o));
            if (o.saved) LedgerUi.redraw(this);
            return o;
        }, o -> {
            saving = false;
            if (o.saved) {
                finish();
                return;
            }
            errors = o.errors;
            problem = o.problem != null ? o.problem : errors.isEmpty() ? null : "上面有欄位要改";
            asked = problem == null ? o.ask : null;
            show();
        });
    }

    private static Board.Row row(App app, String symbol) {
        for (Board.Row r : app.board().rows) if (r.symbol().equals(symbol)) return r;
        return null;
    }

    private static boolean touched(Board.Row r) {
        return r != null && r.hedgeTouched != Exposure.Touched.NONE;
    }

    private void delete() {
        if (saving) return;
        saving = true;
        App app = App.get(this);
        String id = around.hedge.id;
        load(() -> {
            String bad = LedgerUi.attempt(() -> app.ledger().deleteHedge(id));
            if (bad == null) LedgerUi.redraw(this);
            return bad;
        }, bad -> {
            saving = false;
            if (bad == null) {
                finish();
                return;
            }
            problem = bad;
            show();
        });
    }

    private void save(App app, Map<String, String> f, String id, String symbol, String seen, Outcome o) {
        synchronized (SAVED) {
            if (SAVED.contains(f.get(TOKEN))) {
                o.saved = true;
                return;
            }
            Ledger l = app.ledger();
            long when = f.containsKey(AT) ? at(f) : app.clock.now();
            if (mode.equals(EDIT)) {
                Ledger.HedgeEdit e = new Ledger.HedgeEdit();
                e.entry = number(f, ENTRY, o, false);
                e.size = number(f, SIZE, o, false);
                e.margin = number(f, MARGIN, o, false);
                e.closeAbove = number(f, ABOVE, o, true);
                if (e.entry != null && e.entry.compareTo(Amounts.parse(HedgeText.entry(l.hedge(id) == null ? around.hedge : l.hedge(id)))) == 0) e.entry = null; // 沒改過，保留原本的精確值
                BigDecimal funding = number(f, FUNDING, o, true);
                if (!o.errors.isEmpty()) return;
                e.funding = funding == null ? BigDecimal.ZERO : f.containsKey(PAID) ? funding.negate() : funding;
                e.note = f.get(NOTE).trim();
                // 頁面開著的時候可能又更新過，要用現在的；只確認看過的 K 棒，還沒收盤的之後照樣提醒
                Board.Row row = row(app, around.now.symbol);
                e.seenUntil = row == null ? 0 : row.hedgeSeenUntil();
                Exposure after = l.previewEdit(id, e); // 找不到這筆的話，這裡就會停
                Hedge old = l.hedge(id);
                o.ask = HedgeText.editing(old, l.fundingTotal(id), l.exposure(old.symbol), after, e.funding,
                        around.price == null ? null : BigDecimal.valueOf(around.price), touched(row));
                if (o.ask != null && !o.ask.equals(seen)) return;
                l.editHedge(id, e);
            } else if (mode.equals(CLOSE)) {
                BigDecimal size = number(f, SIZE, o, false), price = number(f, ENTRY, o, false);
                if (!o.errors.isEmpty()) return;
                boolean dead = f.containsKey(DEAD);
                o.ask = HedgeText.closing(l.previewCloseHedge(id, size, price, when, dead));
                if (!o.ask.equals(seen)) return;
                l.closeHedge(id, size, price, when, dead);
            } else {
                HedgeRequest q = new HedgeRequest();
                q.symbol = symbol;
                q.kind = Hedge.Kind.valueOf(f.get(KIND));
                q.entry = number(f, ENTRY, o, false);
                q.size = number(f, SIZE, o, false);
                boolean more = false;
                for (Hedge h : l.exposure(symbol).hedges) more |= h.kind == q.kind;
                q.margin = number(f, MARGIN, o, more);
                q.closeAbove = number(f, ABOVE, o, true);
                q.openedAt = when;
                q.note = f.get(NOTE).trim();
                if (!o.errors.isEmpty()) return;
                StringBuilder ask = new StringBuilder();
                for (HedgeText.Line x : HedgeText.outcome(l.previewHedge(q), q.kind, from(around, q), q.closeAbove == null)) {
                    // 第一句是避險了幾成，一定要先看過：把 1 張當成 1 顆，存進去就以為有保護
                    if (x.warn() || ask.length() == 0) ask.append(ask.length() == 0 ? "" : "\n").append(x.warn() ? "⚠ " : "").append(x.text());
                }
                if (more && touched(row(app, symbol))) ask.append("\n⚠ ").append(HedgeText.MAYBE_GONE);
                o.ask = ask.toString();
                if (!o.ask.equals(seen)) return;
                l.openHedge(q);
            }
            SAVED.add(f.get(TOKEN));
            o.saved = true;
        }
    }

    private static BigDecimal number(Map<String, String> f, String key, Outcome o, boolean optional) {
        String text = f.get(key);
        if (optional && text.trim().isEmpty()) return null;
        String bad = LedgerWords.numberProblem(text);
        if (bad == null) return Amounts.parse(text);
        o.errors.put(key, bad);
        return null;
    }
}
