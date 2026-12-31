package tw.tradegate;

import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import tw.tradegate.core.board.Board;
import tw.tradegate.core.board.Words;
import tw.tradegate.core.data.Binance;
import tw.tradegate.core.data.ErrorKind;
import tw.tradegate.core.data.FetchException;
import tw.tradegate.core.watch.AddCheck;
import tw.tradegate.core.watch.CoinSearch;
import tw.tradegate.core.watch.Watchlist;
import tw.tradegate.rules.CoinRules;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

/** 幣種管理：搜尋、加入、排序、刪除。 */
public class CoinsActivity extends BaseActivity {
    /** 候選名單上次讀到的時間（手機時間）。 */
    static final String CANDIDATES_AT = "ui.candidatesAt";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    /** 轉向時整份交給新的畫面，所以搜尋的字、檢查到一半的結果和「復原」都不會不見。 */
    private static final class State {
        CoinsActivity page;
        String typed = "";
        List<String> candidates = List.of();
        boolean loading;
        ErrorKind error;
        /** 正在檢查的代號；沒有是 null。 */
        String checking;
        AddCheck.Verdict verdict;
        /** 可以復原的那一個；沒有是 null。 */
        Watchlist.Removed removed;
        /** 下面那條的字；沒有是 null。 */
        String message;

        void later(java.util.function.Consumer<State> change) {
            MAIN.post(() -> {
                change.accept(this);
                if (page != null) page.showAll();
            });
        }
    }

    private record Coin(String symbol, boolean tested, String trouble, boolean held) {}

    private record Coins(List<Coin> rows, boolean broken) {}

    private State state;
    private EditText search;
    private LinearLayout results, notice, list, bar;
    private TextView count;
    private Coins coins;
    private boolean dragging;
    /** 重畫後要把報讀焦點放回哪一列；是那一列說明的開頭。 */
    private String refocus;

    @Override
    protected String title() {
        return "幣種管理";
    }

    @Override
    protected void onCreate(Bundle saved) {
        Object kept = getLastNonConfigurationInstance();
        state = kept instanceof State ? (State) kept : new State();
        if (kept == null && saved != null) state.typed = saved.getString("typed", "");
        state.page = this;
        super.onCreate(saved);
        bar = Ui.column(this);
        bar.setBackground(new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[] {
                new android.graphics.drawable.ColorDrawable(getColor(R.color.line)),
                new android.graphics.drawable.InsetDrawable(new android.graphics.drawable.ColorDrawable(getColor(R.color.card)),
                        0, Math.max(1, Ui.dp(this, 0.5f)), 0, 0)})); // 上緣一條細線，和後面的清單分開
        bar.setPadding(Ui.dp(this, 16), Ui.dp(this, 8), Ui.dp(this, 16), Ui.dp(this, 8));
        bar.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        ViewGroup root = (ViewGroup) scroll.getParent();
        root.addView(bar, root.indexOfChild(scroll) + 1, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        showAll();
        if (!state.loading) loadCandidates(false);
    }

    @Override
    public Object onRetainNonConfigurationInstance() {
        return state;
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString("typed", state.typed);
    }

    @Override
    protected void onRestart() {
        super.onRestart();
        reload();
    }

    @Override
    protected void onDestroy() {
        if (state.page == this) state.page = null;
        if (isFinishing()) forget(state.removed);
        super.onDestroy();
    }

    @Override
    protected void build() {
        content.removeAllViews();
        notice = Ui.column(this);
        content.addView(notice);
        LinearLayout c = Ui.card(this);
        TextView label = Ui.heading(this, "新增幣種");
        c.addView(label);
        search = Ui.input(this, "代號或名稱，例如 sol", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        search.setId(View.generateViewId());
        search.setSaveEnabled(false);
        search.setText(state.typed);
        search.setSelection(search.length());
        label.setLabelFor(search.getId());
        search.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int n) {}

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int n) {}

            @Override
            public void afterTextChanged(Editable e) {
                state.typed = e.toString();
                state.verdict = null;
                showResults();
            }
        });
        c.addView(search, Ui.gap(this, 4));
        results = Ui.column(this);
        c.addView(results);
        content.addView(c, Ui.gap(this, 4));
        count = Ui.heading(this, "觀察清單");
        content.addView(count, Ui.gap(this, 16));
        content.addView(Ui.note(this, CoinsText.ORDER), Ui.gap(this, 4));
        content.addView(Ui.note(this, CoinsText.LIMIT), Ui.gap(this, 4));
        list = Ui.column(this);
        content.addView(list, Ui.gap(this, 4));
        reload();
    }

    @Override
    protected void onDataChanged() {
        if (!isDestroyed()) reload();
    }

    // ---- 讀取 ----

    private static Coins read(App app) {
        Watchlist w = app.watchlist();
        boolean broken = w.broken();
        Set<String> held = app.book().account.heldSymbols;
        List<Coin> out = new ArrayList<>();
        for (Board.Row r : app.board().rows) {
            out.add(new Coin(r.symbol(), r.check.tested, CoinsText.trouble(r.coin, r.block, r.check.mid.barsMissing),
                    held.contains(r.symbol())));
        }
        return new Coins(out, broken);
    }

    private void reload() {
        App app = App.get(this);
        Io.run(this, () -> read(app), c -> {
            coins = c;
            showAll();
        }, () -> say("讀不到手機裡存的清單，請關掉 App 再開一次。"));
    }

    private void loadCandidates(boolean force) {
        App app = App.get(this);
        State s = state;
        s.loading = true;
        s.error = null;
        Io.NET.execute(() -> {
            List<String> have = List.of();
            ErrorKind error = null;
            try {
                have = app.store.candidates();
                List<String> first = have;
                s.later(x -> x.candidates = first);
                if (force || CoinsText.candidatesDue(have.size(), savedAt(app), app.clock.now())) {
                    if (app.store.limited()) throw new FetchException(ErrorKind.RATE_LIMITED, 0);
                    have = new ArrayList<>(new Binance(app.http).tradingPrices().keySet());
                    app.store.saveCandidates(have);
                    app.kv.put(CANDIDATES_AT, Long.toString(app.clock.now()));
                }
            } catch (FetchException e) {
                if (e.code != 0) app.store.noteFailure(e);
                error = e.kind;
            } catch (RuntimeException e) {
                android.util.Log.w("trade-gate", "candidates", e); // 存不進去也能先用這一份
            }
            List<String> got = have;
            ErrorKind why = error;
            s.later(x -> {
                x.loading = false;
                x.candidates = got;
                x.error = why;
            });
        });
    }

    private static long savedAt(App app) {
        try {
            String t = app.kv.get(CANDIDATES_AT);
            return t == null ? 0 : Long.parseLong(t);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    // ---- 改動 ----

    /** 改清單、回報一句話，再重畫小工具。在背景做。 */
    private void change(Function<App, java.util.function.Consumer<State>> work) {
        App app = App.get(this);
        Context c = getApplicationContext();
        State s = state;
        Io.STORE.execute(() -> {
            try {
                java.util.function.Consumer<State> then = work.apply(app);
                Coins now = read(app);
                s.later(x -> {
                    if (then != null) then.accept(x);
                    if (x.page != null) x.page.coins = now;
                });
                Io.redraw(c);
            } catch (RuntimeException e) {
                android.util.Log.w("trade-gate", "watchlist", e);
                s.later(x -> x.message = Io.SAVE_FAILED);
                MAIN.post(() -> {
                    if (s.page != null) s.page.reload(); // 畫面換回真正存著的順序
                });
            }
        });
    }

    private void check(String symbol) {
        App app = App.get(this);
        State s = state;
        s.checking = symbol;
        s.verdict = null;
        showResults();
        Io.NET.execute(() -> {
            AddCheck.Verdict v = null;
            try {
                v = new AddCheck(new Binance(app.http), app.store).check(symbol, app.watchlist().symbols());
            } catch (RuntimeException e) {
                android.util.Log.w("trade-gate", "check", e);
            }
            AddCheck.Verdict got = v;
            s.later(x -> {
                if (!symbol.equals(x.checking)) return;
                x.checking = null;
                x.verdict = got;
                if (got == null) x.message = Io.SAVE_FAILED;
                // 沒有要提醒的就直接加
                else if (got.addable() && got.warnings.isEmpty() && x.page != null) x.page.add(got);
            });
        });
    }

    private void add(AddCheck.Verdict v) {
        Context c = getApplicationContext();
        change(app -> {
            Watchlist w = app.watchlist();
            Watchlist.Change r = w.add(v);
            int position = w.symbols().indexOf(v.symbol) + 1;
            if (r == Watchlist.Change.OK) Updates.now(c, null);
            return x -> {
                x.verdict = null;
                x.message = r == Watchlist.Change.OK ? CoinsText.added(v.symbol, position) : CoinsText.changed(r, v.symbol);
                if (r != Watchlist.Change.OK) return;
                if (x.removed != null && x.removed.symbol.equals(v.symbol)) x.removed = null;
                x.typed = "";
                if (x.page != null) x.page.search.setText("");
            };
        });
    }

    private void remove(String symbol) {
        change(app -> {
            Watchlist.Removed r = app.watchlist().remove(symbol, app.book().account.heldSymbols);
            return x -> {
                if (r.change == Watchlist.Change.OK) {
                    dropUndo(x);
                    x.removed = r;
                    x.message = CoinsText.removed(symbol);
                } else x.message = CoinsText.changed(r.change, symbol);
            };
        });
    }

    private void undo(Watchlist.Removed r) {
        change(app -> {
            Watchlist.Change done = app.watchlist().undo(r);
            return x -> {
                if (done == Watchlist.Change.OK || done == Watchlist.Change.DUPLICATE) {
                    x.removed = null;
                    x.message = null;
                } else x.message = CoinsText.changed(done, r.symbol);
            };
        });
    }

    /** 不能復原了，才清掉下載過的 K 棒。 */
    private void dropUndo(State x) {
        Watchlist.Removed old = x.removed;
        x.removed = null;
        forget(old);
    }

    private void forget(Watchlist.Removed r) {
        if (r == null) return;
        App app = App.get(this);
        Io.STORE.execute(() -> {
            try {
                if (!app.watchlist().symbols().contains(r.symbol)) app.store.forget(r.symbol);
            } catch (RuntimeException e) {
                android.util.Log.w("trade-gate", "forget", e); // 只是快取，留著也沒關係
            }
        });
    }

    private void say(String s) {
        state.message = s;
        showBar();
    }

    // ---- 畫面 ----

    private void showAll() {
        if (bar == null || dragging) return;
        showResults();
        showList();
        showBar();
    }

    private void showResults() {
        results.removeAllViews();
        List<String> mine = new ArrayList<>();
        if (coins != null) for (Coin c : coins.rows) mine.add(c.symbol);
        List<CoinSearch.Hit> hits = CoinSearch.search(state.typed, state.candidates, mine);
        CoinsText.Search s = CoinsText.search(state.typed, state.loading, state.error, state.candidates.size(), hits.size());
        TextView t = s.warning() ? Ui.warn(this, s.message()) : Ui.note(this, s.message());
        t.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        results.addView(t, Ui.gap(this, 4));
        if (s.retry()) {
            results.addView(Ui.button(this, "重試", false, () -> {
                loadCandidates(true);
                showResults();
            }), Ui.gap(this, 6));
        }
        for (CoinSearch.Hit h : hits.subList(0, Math.min(hits.size(), CoinsText.MAX_HITS))) results.addView(hit(h), Ui.gap(this, 6));
    }

    private View hit(CoinSearch.Hit h) {
        LinearLayout c = Ui.column(this);
        LinearLayout r = Ui.row(this);
        LinearLayout.LayoutParams wide = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        r.setMinimumHeight(Ui.dp(this, 48));
        r.addView(CoinIcon.view(this, h.base));
        r.addView(Ui.body(this, h.base), wide);
        String no = CoinsText.cannotAdd(h.status);
        boolean mine = state.verdict != null && state.verdict.symbol.equals(h.symbol);
        if (no != null) {
            TextView why = Ui.note(this, no);
            why.setGravity(Gravity.END);
            r.addView(why, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        } else if (h.symbol.equals(state.checking)) {
            r.addView(Ui.note(this, "檢查中…"));
        } else if (!mine) {
            TextView b = Ui.button(this, "加入", true, () -> check(h.symbol));
            b.setContentDescription("加入 " + h.base);
            enable(b, state.checking == null);
            r.addView(b);
        }
        c.addView(r);
        if (mine) {
            List<String> said = CoinsText.verdict(state.verdict);
            for (int i = 0; i < said.size(); i++) {
                c.addView(i == 0 ? Ui.body(this, said.get(i)) : Ui.bullet(Ui.warn(this, said.get(i))), Ui.gap(this, 4));
            }
            AddCheck.Verdict v = state.verdict;
            if (v.addable()) c.addView(Ui.button(this, "知道了，加入 " + h.base, true, () -> add(v)), Ui.gap(this, 8));
            c.addView(Ui.button(this, v.addable() ? "先不要" : "關閉", false, () -> {
                state.verdict = null;
                showResults();
            }), Ui.gap(this, 8));
        }
        return c;
    }

    private static void enable(View v, boolean on) {
        v.setEnabled(on);
        v.setAlpha(on ? 1 : 0.4f);
    }

    private void showList() {
        notice.removeAllViews();
        list.removeAllViews();
        if (coins == null) return;
        if (coins.broken) {
            LinearLayout c = Ui.card(this);
            c.addView(Ui.warn(this, CoinsText.BROKEN));
            c.addView(Ui.button(this, "知道了，用現在這份", false, () -> change(app -> {
                app.watchlist().acknowledge();
                return null;
            })), Ui.gap(this, 8));
            notice.addView(c, Ui.gap(this, 4));
        }
        int n = coins.rows.size();
        count.setText("觀察清單（" + n + "／" + CoinRules.MAX_COINS + "）");
        if (n == 0) list.addView(Ui.body(this, "清單是空的。上面可以搜尋並加入。"), Ui.gap(this, 8));
        for (int i = 0; i < n; i++) list.addView(row(coins.rows.get(i), i, n));
        if (refocus != null) {
            // 重畫後報讀的位置要留在同一個幣，才能連續移動
            for (int i = 0; i < n; i++) {
                View b = ((ViewGroup) list.getChildAt(i)).getChildAt(0);
                if (!b.getContentDescription().toString().startsWith(refocus)) continue;
                b.post(() -> b.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
            }
            refocus = null;
        }
    }

    private View row(Coin coin, int i, int n) {
        String base = Words.base(coin.symbol);
        LinearLayout outer = Ui.column(this);
        outer.setPadding(0, Ui.dp(this, 8), 0, 0);
        LinearLayout c = Ui.card(this);
        c.setOrientation(LinearLayout.HORIZONTAL);
        c.setGravity(Gravity.CENTER_VERTICAL);
        c.setPadding(Ui.dp(this, 14), Ui.dp(this, 6), Ui.dp(this, 4), Ui.dp(this, 6));
        outer.addView(c);
        c.addView(CoinIcon.view(this, base));
        LinearLayout words = Ui.column(this);
        words.addView(Ui.heading(this, base));
        words.addView(coin.tested ? Ui.note(this, "回測過") : Ui.warn(this, Words.UNTESTED_SHORT));
        if (coin.trouble != null) words.addView(Ui.warn(this, coin.trouble));
        if (coin.held) words.addView(Ui.note(this, "有沒結束的模擬單"));
        c.addView(words, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView delete = Ui.text(this, "刪除", 14, R.color.accent);
        delete.setGravity(Gravity.CENTER);
        delete.setMinHeight(Ui.dp(this, 48));
        delete.setPadding(Ui.dp(this, 10), 0, Ui.dp(this, 10), 0);
        delete.setContentDescription("刪除 " + base);
        delete.setMinWidth(Ui.dp(this, 48));
        delete.setFocusable(true);
        delete.setBackground(Ui.press(this, 10));
        delete.setOnClickListener(v -> remove(coin.symbol));
        c.addView(delete);
        TextView grip = Ui.text(this, "☰", 20, R.color.sub);
        grip.setGravity(Gravity.CENTER);
        grip.setMinHeight(Ui.dp(this, 48));
        grip.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO); // 報讀時用整列的上移、下移
        c.addView(grip, new LinearLayout.LayoutParams(Ui.dp(this, 48), ViewGroup.LayoutParams.WRAP_CONTENT));
        grip.setOnTouchListener(reorder(coin.symbol, i, outer, false));
        c.setOnTouchListener(reorder(coin.symbol, i, outer, true));
        StringBuilder said = new StringBuilder(place(base)).append(i + 1);
        for (int k = 1; k < words.getChildCount(); k++) said.append("，").append(((TextView) words.getChildAt(k)).getText());
        c.setContentDescription(said);
        c.setFocusable(true);
        c.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override
            public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                if (i > 0) info.addAction(new AccessibilityNodeInfo.AccessibilityAction(R.id.move_up, "上移"));
                if (i < n - 1) info.addAction(new AccessibilityNodeInfo.AccessibilityAction(R.id.move_down, "下移"));
            }

            @Override
            public boolean performAccessibilityAction(View host, int action, Bundle args) {
                if (action != R.id.move_up && action != R.id.move_down) {
                    return super.performAccessibilityAction(host, action, args);
                }
                move(coin.symbol, action == R.id.move_up);
                return true;
            }
        });
        return outer;
    }

    private static String place(String base) {
        return base + "，排第 ";
    }

    private Reorder reorder(String symbol, int i, View row, boolean hold) {
        return new Reorder(scroll, list, row, hold, () -> dragging = true, to -> {
            dragging = false;
            if (to == i) showAll(); // 拖曳時可能有新資料沒畫
            else {
                List<Coin> moved = new ArrayList<>(coins.rows);
                moved.add(to, moved.remove(i));
                coins = new Coins(moved, coins.broken); // 先照放開的樣子畫，不要跳回去再跳過來
                showAll();
                change(app -> {
                    app.watchlist().moveTo(symbol, to);
                    return null;
                });
            }
        });
    }

    private void move(String symbol, boolean up) {
        change(app -> {
            Watchlist w = app.watchlist();
            if (up) w.moveUp(symbol);
            else w.moveDown(symbol);
            int position = w.symbols().indexOf(symbol) + 1;
            return x -> {
                if (x.page == null) return;
                x.page.list.announceForAccessibility(Words.base(symbol) + " 現在排第 " + position);
                x.page.refocus = place(Words.base(symbol));
            };
        });
    }

    private void showBar() {
        bar.removeAllViews();
        bar.setVisibility(state.message == null ? View.GONE : View.VISIBLE);
        if (state.message == null) return;
        bar.addView(Ui.body(this, state.message));
        LinearLayout buttons = Ui.row(this); // 按鈕放下一行，字放大時才不會把訊息擠成一條
        Watchlist.Removed r = state.removed;
        if (r != null) {
            TextView b = Ui.button(this, "復原 " + Words.base(r.symbol), true, () -> undo(r));
            buttons.addView(b, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        }
        TextView x = Ui.button(this, "關閉", false, () -> {
            dropUndo(state);
            say(null);
        });
        x.setContentDescription("關閉訊息");
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        if (r != null) p.leftMargin = Ui.dp(this, 6);
        buttons.addView(x, p);
        bar.addView(buttons, Ui.gap(this, 6));
    }
}
