package tw.tradegate;

import android.app.AlertDialog;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import tw.tradegate.core.board.Busy;
import tw.tradegate.core.board.Words;
import tw.tradegate.core.data.CoinStore;
import tw.tradegate.core.data.Refresher;
import tw.tradegate.core.practice.Candle;
import tw.tradegate.core.practice.Choice;
import tw.tradegate.core.practice.Question;
import tw.tradegate.core.practice.Reason;
import tw.tradegate.core.practice.Reveal;
import tw.tradegate.core.practice.Score;
import tw.tradegate.core.practice.Step;
import tw.tradegate.core.practice.Verdict;
import tw.tradegate.rules.Market;
import tw.tradegate.rules.MidTermReplay.Exit;

import java.util.List;

/**
 * 練習：真實歷史日線，先作答，再一天一天播放，最後才揭曉是哪個幣、哪一天。
 *
 * 揭曉之前，畫面上的任何東西（文字、朗讀說明、存檔、紀錄檔）都不能看得出幣名、日期或之後的走勢。
 */
public class PracticeActivity extends BaseActivity {
    private static final long STEP_MS = 600;
    private static final String SCALED = "價格換算過：題目第一根收盤當作 100。";

    private final Handler ticker = new Handler(Looper.getMainLooper());
    private final Runnable tick = this::tick;
    private PracticeGame game;
    private AlertDialog dialog;
    /** 目前組好的是哪個階段；同一階段播放時只改內容，不重組，朗讀和捲動位置才不會跳。 */
    private PracticeGame.Phase built;
    private CandleChart chart;
    private TextView status, auto;
    private LinearLayout numbers;

    @Override
    protected String title() {
        return "練習";
    }

    @Override
    protected void onCreate(Bundle state) {
        Object kept = getLastNonConfigurationInstance();
        game = kept != null ? (PracticeGame) kept : new PracticeGame(App.get(this));
        game.view = this::refresh;
        super.onCreate(state);
    }

    @Override
    public Object onRetainNonConfigurationInstance() {
        return game;
    }

    @Override
    protected void onStart() {
        super.onStart();
        // 離開時可能錯過更新通知
        if (game.phase == PracticeGame.Phase.NO_DATA) game.onDataChanged();
        schedule();
    }

    @Override
    protected void onStop() {
        ticker.removeCallbacks(tick);
        // 轉螢幕繼續播；真的離開就暫停
        if (!isChangingConfigurations() && game.playing) {
            game.playing = false;
            update();
        }
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        if (dialog != null) dialog.dismiss();
        game.view = null;
        super.onDestroy();
    }

    /** 進行中的題目不能因為背景更新而重來。 */
    @Override
    protected void onDataChanged() {
        game.onDataChanged();
        if (game.phase == PracticeGame.Phase.NO_DATA) build();
    }

    private void refresh() {
        if (built == PracticeGame.Phase.PLAYING && game.phase == built) {
            update();
            return;
        }
        boolean moved = built != game.phase;
        build();
        if (!moved) return;
        scroll.scrollTo(0, 0);
        // 整頁換掉了，念出第一句，看不到畫面的人才知道
        if (content.getChildAt(0) instanceof TextView) {
            content.announceForAccessibility(((TextView) content.getChildAt(0)).getText());
        }
    }

    private void tick() {
        game.step();
        schedule();
    }

    private void schedule() {
        ticker.removeCallbacks(tick);
        if (game.playing) ticker.postDelayed(tick, STEP_MS);
    }

    @Override
    protected void build() {
        built = game.phase;
        content.removeAllViews();
        content.setKeepScreenOn(false);
        chart = null;
        status = auto = null;
        numbers = null;
        switch (game.phase) {
            case LOADING:
                add(Ui.note(this, "正在出題…"), 8);
                break;
            case FAILED:
                add(Ui.warn(this, "這次沒辦法出題。可能是手機空間不足，存不進資料。"), 8);
                add(Ui.button(this, "再試一次", true, game::next), 12);
                break;
            case NO_DATA:
                noData();
                break;
            case QUESTION:
                question();
                break;
            case PLAYING:
                playing();
                break;
            default:
                done();
        }
    }

    private void add(View v, float top) {
        content.addView(v, Ui.gap(this, top));
    }

    // ---- 沒有資料 ----

    private void noData() {
        add(Ui.heading(this, "日線不夠，還不能出題"), 8);
        add(Ui.body(this, "題目用手機上存的真實歷史日線。一個幣要有至少 " + PracticeGame.MIN_BARS
                + " 根連續日線，裡面也要有規則會開單的日子。"), 8);
        add(Ui.body(this, "觀察清單有 " + game.coins + " 個幣，日線夠長的有 " + game.usable + " 個。"), 8);
        App app = App.get(this);
        Busy.State busy = app.busyState();
        CoinStore.LastRun last = app.store.lastRun();
        if (busy == Busy.State.BUSY) {
            add(Ui.note(this, "更新中…完成後會自動出題。"), 12);
            return;
        }
        if (busy == Busy.State.TIMED_OUT || last.outcome != null && last.outcome != Refresher.Outcome.DONE) {
            add(Ui.warn(this, "上次更新沒有完成" + (last.error == null ? "。" : "：" + Words.error(last.error) + "。")), 12);
        }
        add(Ui.button(this, "更新資料", true, () -> Updates.now(this, null)), 12);
    }

    // ---- 作答 ----

    private void question() {
        Question q = game.session.question();
        add(Ui.heading(this, "這天收盤後，照中期規則該怎麼做？"), 4);
        add(Ui.body(this, PracticeWords.categoryRule(q.category)), 4);
        addChart();
        LinearLayout row = Ui.row(this);
        for (Choice c : new Choice[] {Choice.LONG, Choice.SHORT, Choice.NONE}) {
            // 三個一樣重要，都用灰底，不暗示哪個才對
            addButton(row, Ui.button(this, PracticeWords.choice(c), false, () -> game.answer(c)));
        }
        add(row, 10);
        addNumbers();
        addLegend(false);
        if (PracticeWords.answered(game.score) > 0) add(Ui.note(this, PracticeWords.total(game.score)), 12);
        if (game.score.unreadable()) add(unreadable(), 8);
    }

    private void addButton(LinearLayout row, View b) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1);
        if (row.getChildCount() > 0) p.setMarginStart(Ui.dp(this, 8));
        row.addView(b, p);
    }

    // ---- 播放 ----

    private void playing() {
        Verdict v = game.session.verdict();
        add(Ui.heading(this, PracticeWords.verdict(v)), 4);
        addChart();
        LinearLayout row = Ui.row(this);
        addButton(row, Ui.button(this, "下一天", true, this::tick));
        auto = Ui.button(this, "", false, () -> {
            game.playing = !game.playing;
            update();
            schedule();
        });
        addButton(row, auto);
        add(row, 10);
        status = Ui.body(this, "");
        LinearLayout card = Ui.card(this);
        card.addView(status);
        add(card, 10);
        add(Ui.button(this, "直接看結果", false, game::skip), 10);
        addReasons(v);
        addNumbers();
        addLegend(true);
        update();
    }

    /** 播放一天之後要變的東西。 */
    private void update() {
        showChart();
        if (built != PracticeGame.Phase.PLAYING) return;
        content.setKeepScreenOn(game.playing);
        // 自動播放每 0.6 秒換一次，朗讀會追不上；手動時才念
        status.setAccessibilityLiveRegion(game.playing ? View.ACCESSIBILITY_LIVE_REGION_NONE
                : View.ACCESSIBILITY_LIVE_REGION_POLITE);
        auto.setText(game.playing ? "暫停" : "播放");
        auto.setContentDescription(game.playing ? "暫停自動播放" : "自動播放，每 0.6 秒一天");
        List<Step> steps = game.session.steps();
        status.setText(steps.isEmpty() ? PracticeWords.play(game.session.verdict())
                : PracticeWords.step(steps.get(steps.size() - 1)));
    }

    // ---- 揭曉 ----

    private void done() {
        Verdict v = game.session.verdict();
        Reveal r = game.session.reveal();
        List<Step> steps = game.session.steps();
        add(Ui.heading(this, PracticeWords.verdict(v)), 4);

        LinearLayout card = Ui.card(this);
        card.addView(Ui.heading(this, "揭曉：" + PracticeWords.coin(r)));
        card.addView(Ui.body(this, "出題日 " + PracticeWords.date(r.decisionTime) + "，收盤 "
                + Words.price(r.decisionClose) + " USDT"), Ui.gap(this, 4));
        if (!Market.isTested(r.symbol)) card.addView(Ui.warn(this, Words.UNTESTED), Ui.gap(this, 4));
        card.addView(Ui.body(this, steps.isEmpty() ? PracticeWords.play(v)
                : PracticeWords.ended(steps.get(steps.size() - 1))), Ui.gap(this, 8));
        card.addView(Ui.pair(this, "你的結果", PracticeWords.yours(r, v)), Ui.gap(this, 8));
        card.addView(Ui.pair(this, "規則的結果", PracticeWords.rules(r)));
        Reveal.Trade t = r.yours != null ? r.yours : r.rules;
        if (t != null) {
            if (t.exit == Exit.OPEN) card.addView(Ui.warn(this, PracticeWords.ESTIMATE), Ui.gap(this, 4));
            card.addView(Ui.note(this, PracticeWords.R_MEANING), Ui.gap(this, 4));
        }
        add(card, 10);
        add(Ui.button(this, "下一題", true, game::next), 10);

        addChart();
        if (t != null) {
            LinearLayout real = titled("真實價格（USDT）");
            for (String[] p : PracticeWords.trade(t)) real.addView(Ui.pair(this, p[0], p[1]));
            real.addView(Ui.note(this, "圖上從 " + PracticeWords.date(r.firstTime) + " 播到 "
                    + PracticeWords.date(r.lastTime) + "。日期是 UTC，日線在台北早上 8 點收盤。"), Ui.gap(this, 4));
            add(real, 10);
        }
        addReasons(v);
        addScore();
        addLegend(true);
    }

    private void addScore() {
        Score s = game.score;
        LinearLayout card = titled("照規則的統計");
        if (game.scoreFailed) card.addView(Ui.warn(this, "這題沒有計入統計：手機存不進去。"), Ui.gap(this, 4));
        if (s.unreadable()) card.addView(unreadable(), Ui.gap(this, 4));
        card.addView(Ui.pair(this, "規則要開單的題目", PracticeWords.count(s.signalMatched(), s.signalMissed())));
        card.addView(Ui.pair(this, "規則不開單的題目", PracticeWords.count(s.otherMatched(), s.otherMissed())));
        card.addView(Ui.note(this, PracticeWords.SCORE_MEANING), Ui.gap(this, 4));
        if (PracticeWords.answered(s) > 0) {
            card.addView(Ui.button(this, "清除統計", false, this::confirmReset), Ui.gap(this, 10));
        }
        add(card, 10);
    }

    private TextView unreadable() {
        return Ui.warn(this, "之前的統計讀不出來，所以從 0 開始。");
    }

    private void confirmReset() {
        dialog = new AlertDialog.Builder(this).setTitle("清除統計？")
                .setMessage("會把 " + PracticeWords.answered(game.score) + " 題的紀錄歸零，不能復原。")
                .setNegativeButton("取消", null)
                .setPositiveButton("清除", (d, w) -> {
                    String said = "統計已清除";
                    try {
                        game.score.reset();
                        game.scoreFailed = false;
                    } catch (RuntimeException e) {
                        said = "清除失敗：手機存不進去";
                    }
                    android.widget.Toast.makeText(this, said, android.widget.Toast.LENGTH_SHORT).show();
                    build();
                }).show();
    }

    // ---- 共用 ----

    private LinearLayout titled(String title) {
        LinearLayout card = Ui.card(this);
        card.addView(Ui.heading(this, title));
        return card;
    }

    private void addChart() {
        LinearLayout card = Ui.card(this);
        int p = Ui.dp(this, 8);
        card.setPadding(p, p, p, p);
        chart = new CandleChart(this);
        card.addView(chart);
        add(card, 10);
        showChart();
    }

    private void showChart() {
        if (chart != null) {
            List<Candle> q = game.session.question().candles;
            List<Step> steps = game.session.steps();
            chart.show(q, game.session.verdict(), steps);
            chart.setContentDescription(PracticeWords.chart(q, game.session.verdict(), steps));
        }
        if (numbers != null) fillNumbers();
    }

    private void addNumbers() {
        LinearLayout card = titled("圖上最後一天的數字");
        numbers = Ui.column(this);
        card.addView(numbers);
        card.addView(Ui.note(this, SCALED), Ui.gap(this, 4));
        add(card, 10);
        fillNumbers();
    }

    private void fillNumbers() {
        List<Candle> q = game.session.question().candles;
        List<Step> steps = game.session.steps();
        String[][] rows = PracticeWords.numbers(steps.isEmpty() ? q.get(q.size() - 1) : steps.get(steps.size() - 1).candle);
        for (int i = 0; i < rows.length; i++) {
            if (numbers.getChildCount() <= i) numbers.addView(Ui.pair(this, rows[i][0], rows[i][1]));
            else ((TextView) ((LinearLayout) numbers.getChildAt(i)).getChildAt(1)).setText(rows[i][1]);
        }
    }

    private void addReasons(Verdict v) {
        LinearLayout card = titled("規則的理由");
        for (Reason r : v.reasons) card.addView(Ui.bullet(Ui.body(this, PracticeWords.reason(r))), Ui.gap(this, 4));
        // 揭曉後畫面上也有真實價格，要說清楚這裡不是
        if (game.phase == PracticeGame.Phase.DONE) card.addView(Ui.note(this, SCALED), Ui.gap(this, 4));
        add(card, 10);
    }

    private void addLegend(boolean trade) {
        LinearLayout card = titled("圖例");
        key(card, CandleChart.Mark.UP, "空心、綠色：漲（收盤沒有低於開盤）");
        key(card, CandleChart.Mark.DOWN, "實心、紅色：跌");
        key(card, CandleChart.Mark.SMA, "實線：200 日均線");
        key(card, CandleChart.Mark.HIGH, "長虛線：20 日最高收盤");
        key(card, CandleChart.Mark.LOW, "點線：20 日最低收盤");
        if (trade && !Double.isNaN(game.session.verdict().entry)) {
            key(card, CandleChart.Mark.ENTRY, "圓圈和細線：進場價");
            key(card, CandleChart.Mark.STOP, "粗階梯線：止損");
            key(card, CandleChart.Mark.EXIT, "叉：出場");
        }
        add(card, 10);
    }

    private void key(LinearLayout card, CandleChart.Mark mark, String text) {
        TextView t = Ui.note(this, text);
        t.setCompoundDrawablesRelative(new CandleChart.Key(this, mark), null, null, null);
        t.setCompoundDrawablePadding(Ui.dp(this, 10));
        card.addView(t, Ui.gap(this, 6));
    }
}
