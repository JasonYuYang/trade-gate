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
            {"判斷", MainActivity.class},
            {"幣種", CoinsActivity.class},
            {"練習", PracticeActivity.class},
            {"帳本", LedgerActivity.class},
            {"說明", HelpActivity.class},
    };

    protected LinearLayout content;
    protected ScrollView scroll;
    private int version;
    private final Runnable listener = this::changed;

    /** 頁面標題。 */
    protected abstract String title();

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
        TextView t = Ui.text(this, title(), 20, R.color.ink);
        t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        t.setPadding(Ui.dp(this, 16), Ui.dp(this, 12), Ui.dp(this, 16), Ui.dp(this, 8));
        root.addView(t);
        content = Ui.column(this);
        content.setPadding(Ui.dp(this, 12), 0, Ui.dp(this, 12), Ui.dp(this, 24));
        scroll = new ScrollView(this);
        scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        if (TABS.length > 1) root.addView(tabs());
        setContentView(root);
        version = Updates.VERSION.get();
        build();
    }

    private View tabs() {
        LinearLayout bar = Ui.row(this);
        bar.setBackgroundColor(getColor(R.color.card));
        for (Object[] tab : TABS) {
            boolean here = tab[1] == getClass();
            TextView t = Ui.text(this, (String) tab[0], 14, here ? R.color.accent : R.color.sub);
            t.setGravity(Gravity.CENTER);
            t.setMinHeight(Ui.dp(this, 52));
            t.setSelected(here);
            t.setOnClickListener(v -> {
                if (!here) startActivity(new Intent(this, (Class<?>) tab[1]).addFlags(
                        Intent.FLAG_ACTIVITY_REORDER_TO_FRONT | Intent.FLAG_ACTIVITY_NO_ANIMATION));
            });
            bar.addView(t, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        }
        return bar;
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
