package tw.tradegate;

import android.content.Intent;
import android.graphics.drawable.RippleDrawable;
import android.content.res.ColorStateList;
import android.os.Bundle;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.LinearLayout;

import tw.tradegate.core.board.Board;
import tw.tradegate.core.board.Busy;
import tw.tradegate.core.board.Plan;
import tw.tradegate.core.board.StopAdvice;
import tw.tradegate.core.board.Words;
import tw.tradegate.rules.Market;

import java.time.ZoneId;

/** 今天的總覽：每個幣一塊，寫結論和理由；點一下看判斷頁。 */
public class MainActivity extends BaseActivity {
    /** 小工具點某個幣時帶進來的代號，例如 SOLUSDT。 */
    static final String EXTRA_SYMBOL = "symbol";

    private boolean asked;

    @Override
    protected String title() {
        return getString(R.string.app_name);
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        // 轉向或從最近使用的 App 回來時，不要再跳一次
        if (state == null && (getIntent().getFlags() & Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) == 0) {
            openSymbol(getIntent());
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        openSymbol(intent);
    }

    /** 這一頁是公開的，別的 App 也能送字進來：只認觀察清單裡的代號。 */
    private void openSymbol(Intent intent) {
        String symbol = intent.getStringExtra(EXTRA_SYMBOL);
        if (symbol == null) return;
        Io.run(this, () -> App.get(this).watchlist().symbols().contains(symbol), ok -> {
            if (ok) startActivity(JudgeActivity.intent(this, symbol));
        }, () -> { });
    }

    @Override
    protected void onRestart() {
        super.onRestart();
        build(); // 停著的時候收不到更新
    }

    @Override
    protected void build() {
        App app = App.get(this);
        Io.run(this, app::board, b -> show(b, app.busyState()), () -> {
            content.removeAllViews();
            content.addView(Ui.warn(this, "讀不到手機裡存的資料，請關掉 App 再開一次。"));
        });
    }

    private void show(Board b, Busy.State busy) {
        // 資料不是今天的，打開 App 就順便更新一次
        if (!asked && busy == Busy.State.IDLE && b.freshness != Board.Freshness.FRESH && !b.rows.isEmpty()) {
            asked = true;
            Updates.now(this, null);
        }
        ZoneId zone = ZoneId.systemDefault();
        content.removeAllViews();
        if (b.rows.isEmpty()) {
            content.addView(Ui.body(this, "觀察清單是空的。到「幣種」加入要看的幣。"));
            return;
        }
        String status = Words.status(b, busy, zone);
        content.addView(Words.statusIsWarning(b, busy) ? Ui.warn(this, status) : Ui.note(this, status), Ui.gap(this, 4));
        LinearLayout sum = Ui.card(this);
        sum.addView(Ui.heading(this, Words.counts(b)));
        sum.addView(Ui.body(this, Words.openRisk(b)), Ui.gap(this, 4));
        sum.addView(Ui.body(this, Words.nextEvent(b, zone)), Ui.gap(this, 2));
        content.addView(sum, Ui.gap(this, 8));
        content.addView(Ui.button(this, "↻ 更新", false, () -> Updates.now(this, null)), Ui.gap(this, 8));
        content.addView(Ui.note(this, "點一個幣，看完整理由和下單數字。"), Ui.gap(this, 8));
        for (Board.Row r : b.byUrgency()) content.addView(card(r), Ui.gap(this, 10));
    }

    private LinearLayout card(Board.Row r) {
        LinearLayout c = Ui.card(this);
        Plan p = r.main();
        String way = p == r.shortTerm ? "短期" : "";
        android.widget.TextView head = Ui.heading(this, Words.base(r.symbol()) + "　" + way + Words.verdict(p));
        if (p.canOpen()) head.setTextColor(getColor(R.color.accent));
        c.addView(head);
        for (StopAdvice s : r.stops) c.addView(Ui.warn(this, Words.stop(s)), Ui.gap(this, 4));
        for (String reason : Words.reasons(r, p)) c.addView(Ui.note(this, "・" + reason), Ui.gap(this, 2));
        if (Market.isMajor(r.symbol())) {
            Plan other = p == r.mid ? r.shortTerm : r.mid;
            c.addView(Ui.note(this, Words.strategy(other.strategy) + "：" + Words.verdict(other)
                    + "　長期：" + JudgeText.longVerdict(r)), Ui.gap(this, 4));
        }
        if (!r.check.tested) c.addView(Ui.warn(this, Words.UNTESTED), Ui.gap(this, 4));
        c.setBackground(new RippleDrawable(ColorStateList.valueOf(getColor(R.color.line)), Ui.round(this, R.color.card, 14), null));
        c.setMinimumHeight(Ui.dp(this, 48));
        c.setOnClickListener(v -> startActivity(JudgeActivity.intent(this, r.symbol())));
        c.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override
            public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo i) {
                super.onInitializeAccessibilityNodeInfo(host, i);
                i.setClassName(Button.class.getName());
                i.addAction(new AccessibilityNodeInfo.AccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, "看判斷"));
            }
        });
        return c;
    }
}
