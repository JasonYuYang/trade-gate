package tw.tradegate;

import android.os.Handler;
import android.os.Looper;

import tw.tradegate.core.practice.Choice;
import tw.tradegate.core.practice.QuestionPicker;
import tw.tradegate.core.practice.Score;
import tw.tradegate.core.practice.Session;
import tw.tradegate.rules.Bar;
import tw.tradegate.rules.Bars;
import tw.tradegate.rules.RuleConfig;

import java.security.SecureRandom;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.function.Supplier;

/**
 * 進行中的練習。轉螢幕時整個交給新的畫面；行程被關掉就沒了，下次重新出題。
 * 分數在作答當下就存好，所以不管哪一種都不會重複計算。除了出題，都在主執行緒用。
 */
final class PracticeGame {
    enum Phase { LOADING, NO_DATA, FAILED, QUESTION, PLAYING, DONE }

    /** 一個幣至少要這麼多根日線才能出題。 */
    static final int MIN_BARS = QuestionPicker.MIN_BEFORE + QuestionPicker.MIN_AFTER + 1;
    /** 測試時換成固定種子。 */
    static Supplier<Random> randoms = SecureRandom::new;

    private final App app;
    private final Handler main = new Handler(Looper.getMainLooper());
    /** 目前的畫面；沒有畫面時是 null。 */
    Runnable view;
    Score score;
    Session session;
    Phase phase = Phase.LOADING;
    /** 夠資料出題的幣數、清單上的幣數。 */
    int usable, coins;
    /** 自動播放中。 */
    boolean playing;
    /** 這一題的統計存不進去。 */
    boolean scoreFailed;
    private boolean loading, dataChanged;

    PracticeGame(App app) {
        this.app = app;
        load();
    }

    private static final class Loaded {
        Session session;
        Score score;
        int usable, coins;
        boolean failed;
    }

    /** 每題都重新讀日線，背景更新過的資料下一題就用得到。 */
    void load() {
        if (loading) return;
        loading = true;
        dataChanged = false;
        boolean readScore = score == null;
        new Thread(() -> {
            Loaded l = new Loaded();
            try {
                if (readScore) l.score = new Score(app.kv);
                pick(l);
            } catch (RuntimeException e) {
                // 例如空間滿了存不進去。只記種類，內容可能看得出是哪個幣
                android.util.Log.w("trade-gate", "practice failed: " + e.getClass().getSimpleName());
                l.failed = true;
            }
            main.post(() -> loaded(l));
        }).start();
    }

    private void pick(Loaded l) {
        Map<String, List<Bar>> daily = new TreeMap<>();
        for (String s : app.watchlist().symbols()) {
            l.coins++;
            List<Bar> bars = app.store.load(s).dailyBars();
            if (bars == null) continue;
            daily.put(s, bars);
            if (bars.size() >= MIN_BARS && Bars.check(bars, RuleConfig.DAY_MS) == Bars.Problem.OK) l.usable++;
        }
        QuestionPicker p = new QuestionPicker(daily, randoms.get(), app.kv);
        if (p.available()) l.session = p.next();
    }

    private void loaded(Loaded l) {
        loading = false;
        if (l.score != null) score = l.score;
        usable = l.usable;
        coins = l.coins;
        session = l.failed ? null : l.session;
        phase = l.failed ? Phase.FAILED : session == null ? Phase.NO_DATA : Phase.QUESTION;
        if (phase == Phase.NO_DATA && dataChanged) load();
        redraw();
    }

    private void redraw() {
        if (view != null) view.run();
    }

    /** 進行中的題目不受影響；只有缺資料時才再試一次。 */
    void onDataChanged() {
        dataChanged = true;
        if (phase == Phase.NO_DATA) load();
    }

    void next() {
        session = null;
        playing = false;
        phase = Phase.LOADING;
        load();
        redraw();
    }

    void answer(Choice c) {
        if (phase != Phase.QUESTION) return;
        session.answer(c);
        scoreFailed = false;
        try {
            score.add(session.verdict());
        } catch (RuntimeException e) {
            scoreFailed = true;
        }
        phase = session.finished() ? Phase.DONE : Phase.PLAYING;
        redraw();
    }

    /** 播一天。 */
    void step() {
        if (phase != Phase.PLAYING) return;
        session.step();
        finishIfOver();
        redraw();
    }

    void skip() {
        if (phase != Phase.PLAYING) return;
        while (!session.finished()) session.step();
        finishIfOver();
        redraw();
    }

    private void finishIfOver() {
        if (!session.finished()) return;
        phase = Phase.DONE;
        playing = false;
    }
}
