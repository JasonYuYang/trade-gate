package tw.tradegate;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import tw.tradegate.core.Settings;
import tw.tradegate.core.board.Board;
import tw.tradegate.core.board.Busy;
import tw.tradegate.core.board.Plan;
import tw.tradegate.core.board.Words;
import tw.tradegate.rules.CoinCheck;
import tw.tradegate.rules.LongTerm;
import tw.tradegate.rules.Strategy;

import java.time.ZoneId;
import java.util.List;
import java.util.function.Function;

/** 一個幣的判斷頁：結論、理由、三個欄位、下單數字、指標。 */
public class JudgeActivity extends BaseActivity {
    private static final long TYPING_MS = 250;

    /** 一次在背景算好的全部內容，畫面上的數字才會是同一組。 */
    private record Model(Board board, Busy.State busy, Double equity, double risk, double rewardRisk) {}

    /** 一個輸入欄位和它下面的說明。 */
    private final class Field {
        final EditText edit;
        final TextView hint;
        final Function<String, NumberInput> parse;

        Field(LinearLayout into, String label, String example, Function<String, NumberInput> parse) {
            this.parse = parse;
            TextView name = Ui.body(JudgeActivity.this, label);
            into.addView(name, Ui.gap(JudgeActivity.this, 10));
            edit = Ui.input(JudgeActivity.this, example, InputType.TYPE_CLASS_TEXT);
            // 只叫出數字鍵盤，不過濾：貼上 1,5 要說看不懂，不能默默變成 15
            edit.setRawInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
            edit.setId(View.generateViewId());
            edit.setSaveEnabled(false); // 自己存，編號每次都不同
            edit.setEnabled(false);
            name.setLabelFor(edit.getId());
            into.addView(edit, Ui.gap(JudgeActivity.this, 4));
            hint = Ui.warn(JudgeActivity.this, "");
            hint.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            into.addView(hint, Ui.gap(JudgeActivity.this, 0));
            edit.addTextChangedListener(new TextWatcher() {
                @Override
                public void beforeTextChanged(CharSequence s, int a, int b, int c) {}

                @Override
                public void onTextChanged(CharSequence s, int a, int b, int c) {}

                @Override
                public void afterTextChanged(Editable e) {
                    check();
                    if (!filling) {
                        arrange();
                        typed();
                    }
                }
            });
            check();
        }

        boolean needsAttention() {
            return edit.length() == 0 || hint.length() > 0;
        }

        NumberInput read() {
            return parse.apply(edit.getText().toString());
        }

        void check() {
            NumberInput n = read();
            String s = n.error != null ? n.error : n.warning;
            // 還沒讀出存的值之前不要先說「請填」
            hint.setText(s == null || !filled ? "" : s);
            hint.setVisibility(hint.length() == 0 ? View.GONE : View.VISIBLE);
        }
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable save = this::save;
    private String symbol;
    private Bundle restored;
    private LinearLayout verdicts, orders, details;
    private Field equity, risk, reward;
    /** 程式正在填欄位，不是使用者在打字。 */
    private boolean filling, filled, waiting, changed;
    /** 計算用的數字平常收起來。 */
    private boolean opened;
    /** 三個數字填好後收成一行，下單數字才不會被擠到下面。 */
    private boolean editing;
    private LinearLayout form;
    private TextView summary, edit;

    static Intent intent(Context c, String symbol) {
        return new Intent(c, JudgeActivity.class).putExtra(MainActivity.EXTRA_SYMBOL, symbol);
    }

    @Override
    protected Class<?> section() {
        return MainActivity.class;
    }

    @Override
    protected String title() {
        return Words.base(symbol) + " 判斷";
    }

    @Override
    protected void onCreate(Bundle state) {
        String s = getIntent().getStringExtra(MainActivity.EXTRA_SYMBOL);
        symbol = s == null ? "" : s;
        restored = state;
        opened = state != null && state.getBoolean("opened");
        editing = state != null && state.getBoolean("editing");
        super.onCreate(state);
    }

    @Override
    protected void build() {
        content.removeAllViews();
        verdicts = Ui.column(this);
        content.addView(verdicts);
        LinearLayout in = Ui.card(this);
        LinearLayout top = Ui.row(this);
        LinearLayout words = Ui.column(this);
        words.addView(Ui.heading(this, "你填的三個數字"));
        summary = Ui.note(this, "");
        words.addView(summary, Ui.gap(this, 2));
        top.addView(words, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        edit = Ui.button(this, "修改", false, () -> {
            editing = !editing;
            arrange();
        });
        edit.setVisibility(View.GONE);
        top.addView(edit);
        in.addView(top);
        form = Ui.column(this);
        form.setVisibility(View.GONE);
        in.addView(form);
        equity = new Field(form, "總資金（USDT）", "例如 10000", NumberInput::equity);
        risk = new Field(form, "每筆風險（%）", "例如 0.5", NumberInput::risk);
        form.addView(Ui.note(this, "碰到止損時，最多虧總資金的百分之幾。"), Ui.gap(this, 2));
        reward = new Field(form, "想要的盈虧比（倍）", "2 到 5", NumberInput::rewardRisk);
        form.addView(Ui.note(this, "目標賺多少 ÷ 止損虧多少。"), Ui.gap(this, 2));
        content.addView(in, Ui.gap(this, 10));
        orders = Ui.column(this);
        content.addView(orders);
        LinearLayout remind = Ui.card(this);
        remind.addView(Ui.warn(this, JudgeText.STOP_REMINDER));
        remind.addView(Ui.note(this, JudgeText.REALITY), Ui.gap(this, 6));
        content.addView(remind, Ui.gap(this, 10));
        details = Ui.column(this);
        content.addView(details);
        refill();
    }

    @Override
    protected void onRestart() {
        super.onRestart();
        // 別的頁可能改過；使用者打到一半、還不能存的字不要蓋掉
        if (valid()) refill();
        else reload();
    }

    @Override
    protected void onDataChanged() {
        if (!isDestroyed()) reload();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putBoolean("opened", opened);
        out.putBoolean("editing", editing);
        if (!filled) return;
        out.putString("equity", equity.edit.getText().toString());
        out.putString("risk", risk.edit.getText().toString());
        out.putString("reward", reward.edit.getText().toString());
    }

    @Override
    protected void onStop() {
        if (waiting) save();
        if (changed) {
            changed = false;
            Context c = getApplicationContext();
            Io.STORE.execute(() -> Io.redraw(c)); // 排在存檔後面；風險會影響小工具的結論
        }
        super.onStop();
    }

    private Model compute() {
        App app = App.get(this);
        Settings s = app.settings;
        return new Model(app.board(), app.busyState(), s.equity(), s.risk(), s.rewardRisk());
    }

    private void reload() {
        Io.run(this, this::compute, this::show, this::failed);
    }

    /** 讀出存的三個數字放進欄位，再畫一次。 */
    private void refill() {
        Io.run(this, this::compute, m -> {
            if (!waiting) fill(m);
            show(m);
        }, this::failed);
    }

    private void fill(Model m) {
        filling = true;
        filled = true;
        Bundle b = restored;
        restored = null;
        set(equity, b, "equity", NumberInput.show(m.equity));
        set(risk, b, "risk", NumberInput.showPercent(m.risk));
        set(reward, b, "reward", NumberInput.show(m.rewardRisk));
        filling = false;
        arrange();
    }

    /** 收起或打開三個欄位。還沒填、填錯或有提醒時一定打開，不能把問題藏起來。 */
    private void arrange() {
        if (!filled) return;
        boolean attention = equity.needsAttention() || risk.needsAttention() || reward.needsAttention();
        if (attention) editing = true;
        form.setVisibility(editing ? View.VISIBLE : View.GONE);
        edit.setVisibility(attention ? View.GONE : View.VISIBLE);
        edit.setText(editing ? "收起" : "修改");
        edit.setContentDescription(editing ? "收起三個數字" : "修改三個數字");
        summary.setText(editing ? "只存在這支手機，每個幣共用。" : "總資金 " + equity.edit.getText() + " USDT・風險 "
                + risk.edit.getText() + "%・盈虧比 " + reward.edit.getText());
    }

    private static void set(Field f, Bundle b, String key, String saved) {
        String s = b == null ? saved : b.getString(key, saved);
        if (!f.edit.getText().toString().equals(s)) f.edit.setText(s);
        f.edit.setEnabled(true);
        f.check();
    }

    private void failed() {
        orders.setAlpha(1);
        orders.removeAllViews();
        orders.addView(Ui.warn(this, Io.SAVE_FAILED), Ui.gap(this, 10));
    }

    // ---- 打字 ----

    private boolean valid() {
        return equity.read().error == null && risk.read().error == null && reward.read().error == null;
    }

    private void typed() {
        waiting = true;
        orders.setAlpha(0.4f); // 下面還是舊數字，先變淡
        handler.removeCallbacks(save);
        handler.postDelayed(save, TYPING_MS);
    }

    private void save() {
        handler.removeCallbacks(save);
        waiting = false;
        changed = true;
        NumberInput e = equity.read(), r = risk.read(), w = reward.read();
        Settings s = App.get(this).settings;
        Io.run(this, () -> {
            if (e.error == null) s.setEquity(e.value);
            if (r.error == null) s.setRisk(r.value);
            if (w.error == null) s.setRewardRisk(w.value);
            return compute();
        }, this::show, this::failed);
    }

    // ---- 畫面 ----

    private void show(Model m) {
        verdicts.removeAllViews();
        details.removeAllViews();
        Board.Row row = null;
        for (Board.Row r : m.board.rows) if (r.symbol().equals(symbol)) row = r;
        if (row == null) {
            orders.removeAllViews();
            verdicts.addView(Ui.warn(this, "這個幣不在觀察清單。要看判斷，先到「幣種」加入。"));
            verdicts.addView(Ui.button(this, "到幣種管理", true, () -> startActivity(new Intent(this, CoinsActivity.class))),
                    Ui.gap(this, 8));
            return;
        }
        ZoneId zone = ZoneId.systemDefault();
        String status = Words.status(m.board, m.busy, zone);
        verdicts.addView(Ui.status(this, status, Words.statusIsWarning(m.board, m.busy)));
        if (!row.check.tested) {
            LinearLayout c = Ui.card(this);
            c.addView(Ui.warn(this, Words.UNTESTED));
            verdicts.addView(c, Ui.gap(this, 10));
        }
        if (row.held() || row.hedge != null) {
            LinearLayout c = Ui.card(this);
            c.addView(Ui.heading(this, "持倉"));
            for (Tile.Text t : Face.stopLines(Face.urgent(row), row, true)) {
                c.addView(t.warn() ? Ui.warn(this, t.words()) : Ui.body(this, t.words()), Ui.gap(this, 4));
            }
            if (row.hedge != null) c.addView(row.hedgeTrouble() ? Ui.warn(this, Words.hedge(row)) : Ui.body(this, Words.hedge(row)), Ui.gap(this, 4));
            if (Words.signalToo(row) != null) c.addView(Ui.body(this, Words.signalToo(row)), Ui.gap(this, 4));
            verdicts.addView(c, Ui.gap(this, 10));
        }
        for (Plan p : List.of(row.mid, row.shortTerm)) {
            if (JudgeText.shown(symbol, p.strategy)) {
                verdict(Words.strategy(p.strategy), Words.verdict(p), Tile.kind(p), Words.explain(row, p));
            }
        }
        if (JudgeText.shown(symbol, Strategy.LONG_TERM)) {
            verdict("長期", JudgeText.longVerdict(row),
                    row.longAdvice == LongTerm.Advice.SELL_ALL ? Tile.Kind.ACT : Tile.Kind.CALM, JudgeText.longReasons(row, m.equity));
        }
        orders(m, row, zone);
        details(row, m, zone);
    }

    private void details(Board.Row row, Model m, ZoneId zone) {
        details.removeAllViews();
        TextView toggle = Ui.opener(this, opened ? "收起計算用的數字" : "看計算用的數字和資料時間", opened, () -> {
            opened = !opened;
            details(row, m, zone);
        });
        details.addView(toggle, Ui.gap(this, 10));
        if (!opened) return;
        LinearLayout c = Ui.card(this);
        c.addView(Ui.heading(this, "計算用的數字"));
        lines(c, JudgeText.indicators(row, m.board.now));
        if (row.mid.signal.kind != CoinCheck.Kind.SIGNAL) c.addView(Ui.note(this, "中期沒有訊號時，止損和距離不能拿來下單。"), Ui.gap(this, 4));
        details.addView(c, Ui.gap(this, 10));
        c = Ui.card(this);
        c.addView(Ui.heading(this, "資料時間"));
        lines(c, JudgeText.times(row, m.board.now, zone));
        details.addView(c, Ui.gap(this, 10));
    }

    private void verdict(String head, String result, Tile.Kind kind, List<String> reasons) {
        LinearLayout c = Ui.card(this);
        LinearLayout top = Ui.row(this);
        top.addView(Ui.heading(this, head), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        top.addView(Ui.pill(this, result, kind));
        c.addView(top);
        for (String s : reasons) c.addView(Ui.body(this, s), Ui.gap(this, 6));
        verdicts.addView(c, Ui.gap(this, 10));
    }

    private void orders(Model m, Board.Row row, ZoneId zone) {
        orders.removeAllViews();
        if (waiting) return; // 又打了新的字，等下一次的結果
        orders.setAlpha(1);
        if (!valid()) {
            LinearLayout c = Ui.card(this);
            c.addView(Ui.warn(this, "欄位有錯，先不算下單數字。上面的結論用的是上次存的數字。"));
            orders.addView(c, Ui.gap(this, 10));
            return;
        }
        if (row.mid.signal.kind != CoinCheck.Kind.SIGNAL && row.shortTerm.signal.kind != CoinCheck.Kind.SIGNAL) {
            LinearLayout c = Ui.card(this);
            c.addView(Ui.body(this, "現在沒有可以做的訊號，所以沒有下單數字。"));
            orders.addView(c, Ui.gap(this, 10));
            return;
        }
        for (Plan p : List.of(row.mid, row.shortTerm)) {
            if (!JudgeText.shown(symbol, p.strategy)) continue;
            JudgeText.Order o = JudgeText.order(row, p, m.equity, m.risk, m.rewardRisk, m.board.now, zone);
            LinearLayout c = Ui.card(this);
            c.addView(Ui.heading(this, Words.strategy(p.strategy) + "下單數字"));
            if (o.none() != null) c.addView(Ui.body(this, o.none()), Ui.gap(this, 4));
            for (String s : o.notes()) c.addView(Ui.warn(this, s), Ui.gap(this, 4));
            lines(c, o.lines());
            if (p.canOpen()) {
                c.addView(Ui.button(this, "記到模擬帳本", false,
                        () -> startActivity(TradeActivity.newTrade(this, symbol, p.strategy))), Ui.gap(this, 8));
            }
            orders.addView(c, Ui.gap(this, 10));
        }
    }

    private void lines(LinearLayout into, List<JudgeText.Line> lines) {
        for (JudgeText.Line l : lines) {
            LinearLayout p = Ui.pair(this, l.name(), l.value());
            // 下單時真的要抄的兩個數字
            if (l.name().equals("數量") || l.name().equals("止損價")) {
                ((TextView) p.getChildAt(1)).setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            }
            into.addView(p);
        }
    }
}
