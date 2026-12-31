package tw.tradegate;

import android.graphics.Typeface;
import android.widget.LinearLayout;
import android.widget.TextView;

import tw.tradegate.core.board.Board;
import tw.tradegate.core.board.Busy;
import tw.tradegate.core.board.Plan;
import tw.tradegate.core.board.StopAdvice;
import tw.tradegate.core.board.Words;

import java.time.ZoneId;

/** 今天的總覽：每個幣一塊，寫結論和理由。 */
public class MainActivity extends BaseActivity {
    /** 小工具點某個幣時帶進來的代號，例如 SOLUSDT。 */
    static final String EXTRA_SYMBOL = "symbol";

    private boolean asked;

    @Override
    protected String title() {
        return getString(R.string.app_name);
    }

    @Override
    protected void build() {
        App app = App.get(this);
        load(app::board, b -> show(b, app.busyState()));
    }

    private void show(Board b, Busy.State busy) {
        // 資料不是今天的，打開 App 就順便更新一次
        if (!asked && busy == Busy.State.IDLE && b.freshness != Board.Freshness.FRESH) {
            asked = true;
            Updates.now(this, null);
        }
        content.removeAllViews();
        String status = Words.status(b, busy, ZoneId.systemDefault());
        content.addView(Words.statusIsWarning(b, busy) ? Ui.warn(this, status) : Ui.note(this, status), Ui.gap(this, 4));
        content.addView(Ui.button(this, "↻ 更新", false, () -> Updates.now(this, null)), Ui.gap(this, 8));
        for (Board.Row r : b.byUrgency()) content.addView(card(r), Ui.gap(this, 10));
    }

    private LinearLayout card(Board.Row r) {
        LinearLayout c = Ui.card(this);
        Plan p = r.main();
        TextView head = Ui.heading(this, Words.base(r.symbol()) + "　" + Words.verdict(p));
        head.setTypeface(Typeface.DEFAULT_BOLD);
        c.addView(head);
        for (StopAdvice s : r.stops) c.addView(Ui.warn(this, Words.stop(s)), Ui.gap(this, 4));
        for (String reason : Words.reasons(r, p)) c.addView(Ui.note(this, "・" + reason), Ui.gap(this, 2));
        if (!r.check.tested) c.addView(Ui.warn(this, Words.UNTESTED), Ui.gap(this, 4));
        return c;
    }
}
