package tw.tradegate;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** 每一頁共用的外框：標題、可捲動的內容、底部分頁。內容由子類別用 Ui 的元件組出來。 */
abstract class BaseActivity extends Activity {
    /** 底部分頁；新的頁在這裡加一行。 */
    private static final Object[][] TABS = {
            {"判斷", MainActivity.class, R.drawable.tab_judge},
            {"幣種", CoinsActivity.class, R.drawable.tab_coins},
            {"練習", PracticeActivity.class, R.drawable.tab_practice},
            {"帳本", LedgerActivity.class, R.drawable.tab_ledger},
            {"說明", HelpActivity.class, R.drawable.tab_help},
    };

    protected LinearLayout content;
    protected ScrollView scroll;
    private int version;
    private final Runnable listener = this::changed;

    /** 頁面標題。 */
    protected abstract String title();

    /** 這一頁屬於哪個分頁；分頁裡再點進去的頁要覆寫，才會亮對的分頁，也才有返回鈕。 */
    protected Class<?> section() {
        return getClass();
    }

    /** 重新組內容。在主執行緒呼叫。 */
    protected abstract void build();

    /** 背景更新有新結果；預設重組整頁。正在輸入文字的頁要自己覆寫，不要把輸入的字清掉。 */
    protected void onDataChanged() {
        if (!isDestroyed()) build();
    }

    private void changed() {
        version = Updates.VERSION.get();
        onDataChanged();
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout root = Ui.column(this);
        root.setBackgroundColor(getColor(R.color.page));
        // targetSdk 35 起畫面會延伸到狀態列和導覽列底下，要自己讓開；鍵盤打開時也要
        root.setOnApplyWindowInsetsListener((v, in) -> {
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets i = in.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                v.setPadding(i.left, i.top, i.right, i.bottom);
            } else {
                v.setPadding(in.getSystemWindowInsetLeft(), in.getSystemWindowInsetTop(),
                        in.getSystemWindowInsetRight(), in.getSystemWindowInsetBottom());
            }
            return in;
        });
        boolean inner = section() != getClass();
        if (inner) {
            TextView back = Ui.icon(Ui.link(this, "返回", this::finish), R.drawable.ic_back, R.color.accent, false);
            back.setContentDescription("返回");
            back.setPadding(Ui.dp(this, 16), 0, Ui.dp(this, 16), 0);
            root.addView(back, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        }
        TextView t = Ui.text(this, title(), 28, R.color.ink);
        if (android.os.Build.VERSION.SDK_INT >= 28) t.setAccessibilityHeading(true);
        t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        t.setPadding(Ui.dp(this, 16), Ui.dp(this, inner ? 0 : 16), Ui.dp(this, 16), Ui.dp(this, 8));
        root.addView(t);
        content = Ui.column(this);
        content.setPadding(Ui.dp(this, 16), 0, Ui.dp(this, 16), Ui.dp(this, 24));
        scroll = new ScrollView(this);
        scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        root.addView(Ui.hairline(this));
        root.addView(tabs());
        setContentView(root);
        version = Updates.VERSION.get();
        build();
    }

    private View tabs() {
        LinearLayout bar = Ui.row(this);
        bar.setBackgroundColor(getColor(R.color.card));
        for (Object[] tab : TABS) {
            boolean here = tab[1] == getClass(), lit = tab[1] == section();
            TextView t = Ui.text(this, (String) tab[0], 12, lit ? R.color.accent : R.color.sub);
            // 不只靠顏色：目前的分頁字比較粗，圖示後面有底色
            if (lit) t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            t.setCompoundDrawablesRelativeWithIntrinsicBounds(null, tabIcon((int) tab[2], lit), null, null);
            t.setCompoundDrawablePadding(Ui.dp(this, 2));
            t.setGravity(Gravity.CENTER);
            t.setMinHeight(Ui.dp(this, 56));
            t.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 6));
            t.setBackground(Ui.press(this, 10));
            t.setFocusable(true);
            t.setSelected(lit);
            t.setOnClickListener(v -> {
                if (!here) startActivity(new Intent(this, (Class<?>) tab[1]).addFlags(
                        Intent.FLAG_ACTIVITY_REORDER_TO_FRONT | Intent.FLAG_ACTIVITY_NO_ANIMATION));
            });
            bar.addView(t, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        }
        return bar;
    }

    private android.graphics.drawable.Drawable tabIcon(int id, boolean lit) {
        android.graphics.drawable.Drawable icon = getDrawable(id).mutate();
        icon.setTint(getColor(lit ? R.color.accent : R.color.sub));
        android.graphics.drawable.GradientDrawable back = Ui.round(this, lit ? R.color.accent_soft : R.color.card, 14);
        android.graphics.drawable.LayerDrawable d = new android.graphics.drawable.LayerDrawable(
                new android.graphics.drawable.Drawable[] {back, icon});
        d.setLayerSize(0, Ui.dp(this, 52), Ui.dp(this, 28));
        d.setLayerSize(1, Ui.dp(this, 22), Ui.dp(this, 22));
        d.setLayerGravity(1, Gravity.CENTER);
        return d;
    }

    @Override
    protected void onStart() {
        super.onStart();
        Updates.LISTENERS.add(listener);
        if (version != Updates.VERSION.get()) changed();
    }

    @Override
    protected void onStop() {
        Updates.LISTENERS.remove(listener);
        super.onStop();
    }

    /** 在背景算，算完回主執行緒；頁面已關就不回呼。 */
    protected <T> void load(java.util.function.Supplier<T> work, java.util.function.Consumer<T> then) {
        new Thread(() -> {
            T v = work.get();
            runOnUiThread(() -> {
                if (!isDestroyed()) then.accept(v);
            });
        }).start();
    }
}
