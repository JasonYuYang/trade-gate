package tw.tradegate;

import android.content.Intent;
import android.widget.TextView;
import android.view.ViewGroup;
import android.content.ComponentName;
import android.appwidget.AppWidgetManager;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.RippleDrawable;
import android.content.res.ColorStateList;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;

import tw.tradegate.core.board.Board;
import tw.tradegate.core.board.Busy;
import tw.tradegate.core.board.Plan;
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
        asked = false;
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

    private static boolean oldHedgePrice(Board b) {
        for (Board.Row r : b.rows) if (r.hedge != null && HedgeText.old(r.coin.price.fetchedAt, b.now)) return true;
        return false;
    }

    private void show(Board b, Busy.State busy) {
        // 資料不是今天的，打開 App 就順便更新一次；有避險空單時，價格超過一小時也更新，不然看不出強平了沒
        if (!asked && busy == Busy.State.IDLE && (b.freshness != Board.Freshness.FRESH || oldHedgePrice(b)) && !b.rows.isEmpty()) {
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
        content.addView(Ui.status(this, status, Words.statusIsWarning(b, busy)));
        LinearLayout sum = Ui.card(this);
        for (String s : Words.hedgeTrouble(b)) sum.addView(Ui.warn(this, "⚠ " + s));
        sum.addView(Ui.headline(this, Words.today(b)));
        String longTerm = Words.longTermToday(b);
        if (longTerm != null) sum.addView(Ui.body(this, longTerm), Ui.gap(this, 4));
        sum.addView(Ui.note(this, Words.openRiskFull(b)), Ui.gap(this, 4));
        sum.addView(Ui.note(this, Words.nextEventFull(b, zone)), Ui.gap(this, 2));
        content.addView(sum, Ui.gap(this, 8));
        content.addView(Ui.note(this, "點一個幣，看原因和下單數字。線是近 30 天的收盤價。"), Ui.gap(this, 12));
        LinearLayout list = Ui.card(this);
        list.setPadding(0, 0, 0, 0);
        list.setClipToOutline(true); // 按下去的底色不要蓋到圓角外面
        boolean fresh = b.freshness == Board.Freshness.FRESH;
        for (Board.Row r : b.byUrgency()) {
            if (list.getChildCount() > 0) {
                View line = Ui.hairline(this);
                ((LinearLayout.LayoutParams) line.getLayoutParams()).leftMargin = Ui.dp(this, 62);
                list.addView(line);
            }
            list.addView(card(r, fresh));
        }
        content.addView(list, Ui.gap(this, 8));
        if (!Widgets.any(this)) pin(); // 放在清單後面：先看今天的結論
    }

    /** 桌面上還沒有小工具時，給一個直接加上去的按鈕。桌面不支援就說怎麼手動加。 */
    private void pin() {
        LinearLayout c = Ui.card(this);
        c.addView(Ui.heading(this, "放到手機桌面"));
        AppWidgetManager m = AppWidgetManager.getInstance(this);
        if (m.isRequestPinAppWidgetSupported()) {
            c.addView(Ui.note(this, "不用打開 App，在桌面就能看今天的結論。"), Ui.gap(this, 4));
            LinearLayout two = Ui.row(this);
            two.addView(Ui.button(this, "小（最要緊的）", false, () -> pin(m, MediumWidget.class)),
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1));
            LinearLayout.LayoutParams right = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1);
            right.leftMargin = Ui.dp(this, 8);
            two.addView(Ui.button(this, "大（全部幣）", false, () -> pin(m, LargeWidget.class)), right);
            c.addView(two, Ui.gap(this, 8));
        } else {
            c.addView(Ui.note(this, "長按桌面空白處 → 小工具 → 找「開單守門」，拖到桌面。"), Ui.gap(this, 4));
        }
        content.addView(c, Ui.gap(this, 16));
    }

    private void pin(AppWidgetManager m, Class<?> type) {
        m.requestPinAppWidget(new ComponentName(this, type), null, null);
    }

    private static LinearLayout.LayoutParams wrap() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    /** 舊資料只畫灰線，不寫漲跌。 */
    private LinearLayout trend(Trend t, boolean fresh) {
        LinearLayout l = Ui.column(this);
        l.setGravity(Gravity.END);
        int color = !fresh ? R.color.old : t.up() ? R.color.up : R.color.down;
        ImageView line = new ImageView(this);
        line.setImageBitmap(t.draw(getResources().getDisplayMetrics().density));
        line.setImageTintList(ColorStateList.valueOf(getColor(color)));
        line.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        l.addView(line, new LinearLayout.LayoutParams(Ui.dp(this, Trend.W), Ui.dp(this, Trend.H)));
        if (fresh) {
            TextView change = Ui.text(this, t.words(), 12, color);
            change.setContentDescription("近 30 天 " + t.words());
            l.addView(change, wrap());
        }
        return l;
    }

    private LinearLayout card(Board.Row r, boolean fresh) {
        // 夠寬時理由寫在代號下面、走勢左邊，和小工具一樣；窄的或字放大時理由用整列的寬度
        boolean beside = getResources().getConfiguration().screenWidthDp >= 390 && getResources().getConfiguration().fontScale < 1.15f;
        LinearLayout c = Ui.row(this);
        c.setGravity(Gravity.TOP);
        c.setPadding(Ui.dp(this, 14), Ui.dp(this, 12), Ui.dp(this, 14), Ui.dp(this, 12));
        c.addView(CoinIcon.view(this, Words.base(r.symbol())));
        LinearLayout words = Ui.column(this);
        c.addView(words, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        Plan p = r.main();
        LinearLayout head = Ui.row(this), left = Ui.column(this);
        if (beside) head.setGravity(Gravity.TOP);
        left.addView(Ui.heading(this, Words.base(r.symbol())));
        head.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        Tile tile = Tile.of(r, fresh);
        // 字放大時先讓出走勢，代號和價格才放得下
        if (tile.trend() != null && getResources().getConfiguration().fontScale < 1.3f) {
            LinearLayout.LayoutParams tp = wrap();
            tp.leftMargin = Ui.dp(this, 10);
            head.addView(trend(tile.trend(), fresh), tp);
        }
        LinearLayout right = Ui.column(this);
        right.setGravity(Gravity.END);
        right.setMinimumWidth(Ui.dp(this, 72));
        if (tile.price() != null) {
            TextView price = Ui.body(this, tile.price());
            price.setTypeface(Typeface.DEFAULT_BOLD);
            right.addView(price, wrap());
        }
        right.addView(Ui.pill(this, tile.pill(), tile.kind()), wrap());
        LinearLayout.LayoutParams rp = wrap();
        rp.leftMargin = Ui.dp(this, 10);
        head.addView(right, rp);
        words.addView(head);
        if (beside) words = left;
        for (Tile.Text t : Face.stopLines(Face.urgent(r), r, false)) words.addView(t.warn() ? Ui.warn(this, t.words()) : Ui.body(this, t.words()), Ui.gap(this, 4));
        if (r.hedge != null) words.addView(r.hedgeTrouble() ? Ui.warn(this, Words.hedge(r)) : Ui.body(this, Words.hedge(r)), Ui.gap(this, 4));
        if (Words.signalToo(r) != null) words.addView(Ui.body(this, Words.signalToo(r)), Ui.gap(this, 4));
        for (String reason : Words.explain(r, p)) words.addView(Ui.note(this, reason), Ui.gap(this, 2));
        if (Market.isMajor(r.symbol())) {
            Plan other = p == r.mid ? r.shortTerm : r.mid;
            words.addView(Ui.note(this, Words.strategy(other.strategy) + "：" + Words.verdict(other)
                    + "・長期：" + JudgeText.longVerdict(r)), Ui.gap(this, 2));
        }
        if (!r.check.tested) words.addView(Ui.warn(this, Words.UNTESTED), Ui.gap(this, 4));
        c.setBackground(new RippleDrawable(ColorStateList.valueOf(getColor(R.color.line)), null, new ColorDrawable(getColor(R.color.card))));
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
