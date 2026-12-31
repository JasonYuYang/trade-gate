package tw.tradegate;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.content.res.ColorStateList;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/** App 各頁共用的元件，外觀才會一致。文字一律用 sp，跟著系統字體大小。 */
final class Ui {
    private Ui() {}

    static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    static LinearLayout column(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    static LinearLayout row(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    static TextView text(Context c, CharSequence s, float sp, int color) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(c.getColor(color));
        t.setLineSpacing(0, 1.15f);
        return t;
    }

    static TextView body(Context c, CharSequence s) {
        return text(c, s, 15, R.color.ink);
    }

    /** 次要說明。 */
    static TextView note(Context c, CharSequence s) {
        return text(c, s, 13, R.color.sub);
    }

    /** 需要注意的事：琥珀色。 */
    static TextView warn(Context c, CharSequence s) {
        return text(c, s, 14, R.color.warn);
    }

    static TextView heading(Context c, CharSequence s) {
        TextView t = text(c, s, 17, R.color.ink);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        if (android.os.Build.VERSION.SDK_INT >= 28) t.setAccessibilityHeading(true);
        return t;
    }

    /** 白底圓角的一塊。 */
    static LinearLayout card(Context c) {
        LinearLayout l = column(c);
        l.setBackground(round(c, R.color.card, 14));
        int p = dp(c, 14);
        l.setPadding(p, p, p, p);
        return l;
    }

    static GradientDrawable round(Context c, int color, float radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(c.getColor(color));
        d.setCornerRadius(dp(c, radius));
        return d;
    }

    /** 讓報讀軟體說它是按鈕。 */
    static final View.AccessibilityDelegate BUTTON = new View.AccessibilityDelegate() {
        @Override
        public void onInitializeAccessibilityNodeInfo(View host, android.view.accessibility.AccessibilityNodeInfo i) {
            super.onInitializeAccessibilityNodeInfo(host, i);
            i.setClassName(android.widget.Button.class.getName());
        }
    };

    /** 按了會跳出選單的一格：現在的值靠左，右邊是上下箭頭，和輸入框排在一起。 */
    static TextView choice(Context c, CharSequence value, Runnable onClick) {
        TextView t = button(c, value, false, onClick);
        t.setTextSize(16);
        t.setTextColor(c.getColor(R.color.ink));
        t.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        t.setPadding(dp(c, 12), dp(c, 8), dp(c, 10), dp(c, 8));
        t.setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, R.drawable.ic_choice, 0);
        t.setCompoundDrawableTintList(ColorStateList.valueOf(c.getColor(R.color.sub)));
        return t;
    }

    /** 主要動作用藍底白字，其他用灰底藍字：黑字留給輸入框，才分得出哪個能按。至少 48dp 高，手指才點得到。 */
    static TextView button(Context c, CharSequence s, boolean primary, Runnable onClick) {
        TextView t = text(c, s, 15, primary ? R.color.on_accent : R.color.accent);
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(dp(c, 48));
        t.setPadding(dp(c, 14), dp(c, 8), dp(c, 14), dp(c, 8));
        t.setBackground(new RippleDrawable(ColorStateList.valueOf(c.getColor(R.color.line)),
                round(c, primary ? R.color.accent : R.color.btn, 10), null));
        t.setClickable(true);
        t.setFocusable(true);
        t.setAccessibilityDelegate(BUTTON);
        t.setOnClickListener(v -> onClick.run());
        return t;
    }

    /** 結論的小標籤，顏色和小工具一樣。 */
    static TextView pill(Context c, CharSequence s, Tile.Kind kind) {
        boolean calm = kind == Tile.Kind.CALM;
        TextView t = text(c, s, 13, calm ? R.color.ink : R.color.card);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(dp(c, 8), dp(c, 2), dp(c, 8), dp(c, 2));
        t.setBackground(round(c, kind == Tile.Kind.LONG ? R.color.up : kind == Tile.Kind.SHORT ? R.color.down
                : calm ? R.color.line : R.color.warn, 6));
        return t;
    }

    /** 同一塊裡兩列之間的細線。 */
    static View hairline(Context c) {
        View v = new View(c);
        v.setBackgroundColor(c.getColor(R.color.line));
        v.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(c, 0.5f))));
        return v;
    }

    /** 更新時間，右邊是更新鈕。 */
    static LinearLayout status(Context c, String words, boolean warning) {
        LinearLayout l = row(c);
        l.addView(warning ? warn(c, words) : note(c, words),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView b = button(c, "更新", false, () -> Updates.now(c, null));
        android.graphics.drawable.Drawable d = c.getDrawable(R.drawable.ic_refresh).mutate();
        d.setBounds(0, 0, dp(c, 18), dp(c, 18));
        d.setTint(c.getColor(R.color.accent));
        b.setCompoundDrawablesRelative(d, null, null, null);
        b.setCompoundDrawablePadding(dp(c, 4));
        l.addView(b);
        return l;
    }

    /** 左邊名稱、右邊數字的一行。 */
    static LinearLayout pair(Context c, CharSequence name, CharSequence value) {
        LinearLayout l = row(c);
        l.setPadding(0, dp(c, 4), 0, dp(c, 4));
        l.addView(note(c, name), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView v = body(c, value);
        v.setGravity(Gravity.END);
        l.addView(v, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.4f));
        return l;
    }

    static EditText input(Context c, String hint, int inputType) {
        EditText e = new EditText(c);
        e.setHint(hint);
        e.setInputType(inputType);
        e.setSingleLine(true);
        e.setTextSize(16);
        e.setTextColor(c.getColor(R.color.ink));
        e.setHintTextColor(c.getColor(R.color.sub));
        e.setMinHeight(dp(c, 48));
        // 系統的底線會往內縮，和標題對不齊；改成填色的框，正在輸入時加藍框
        GradientDrawable on = round(c, R.color.btn, 10);
        on.setStroke(dp(c, 2), c.getColor(R.color.accent));
        android.graphics.drawable.StateListDrawable box = new android.graphics.drawable.StateListDrawable();
        box.addState(new int[] {android.R.attr.state_focused}, on);
        box.addState(new int[0], round(c, R.color.btn, 10));
        e.setBackground(box);
        e.setPadding(dp(c, 12), dp(c, 10), dp(c, 12), dp(c, 10));
        return e;
    }

    /** 上下留間距的參數，寬度填滿。 */
    static LinearLayout.LayoutParams gap(Context c, float top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(c, top);
        return p;
    }
}
