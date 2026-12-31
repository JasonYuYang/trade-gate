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

    /** 一頁裡最重要的一句，比其他標題大。 */
    static TextView headline(Context c, CharSequence s) {
        TextView t = heading(c, s);
        t.setTextSize(22);
        return t;
    }

    /** 條列的一點；折行時和第一個字對齊。 */
    static TextView bullet(TextView t) {
        android.text.SpannableString s = new android.text.SpannableString("・" + t.getText());
        s.setSpan(new android.text.style.LeadingMarginSpan.Standard(0, Math.round(t.getPaint().measureText("・"))), 0, s.length(), 0);
        t.setText(s);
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

    /** 在字的前面或後面放圖示，大小跟著字。 */
    static TextView icon(TextView t, int drawable, int color, boolean end) {
        android.graphics.drawable.Drawable d = t.getContext().getDrawable(drawable).mutate();
        d.setTint(t.getContext().getColor(color));
        int s = Math.round(t.getTextSize() * 1.3f);
        d.setBounds(0, 0, s, s);
        t.setCompoundDrawablesRelative(end ? null : d, null, end ? d : null, null);
        t.setCompoundDrawablePadding(dp(t.getContext(), 4));
        return t;
    }

    /** 次要的小動作：只有藍字，不搶主要按鈕。點得到的範圍一樣是 48dp。 */
    static TextView link(Context c, CharSequence s, Runnable onClick) {
        TextView t = button(c, s, false, onClick);
        t.setTextColor(c.getColor(R.color.accent));
        t.setMinWidth(dp(c, 48));
        t.setBackground(press(c, 10));
        return t;
    }

    /** 沒有底色的東西按下去、或用鍵盤移到時的底色。 */
    static RippleDrawable press(Context c, float radius) {
        return new RippleDrawable(ColorStateList.valueOf(c.getColor(R.color.line)), null, round(c, R.color.card, radius));
    }

    /** 按下去會展開或跳出選單的一格：字靠左，箭頭在右。 */
    static TextView opener(Context c, CharSequence s, boolean up, Runnable onClick) {
        TextView t = button(c, s, false, onClick);
        t.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        return icon(t, up ? R.drawable.ic_up : R.drawable.ic_down, R.color.sub, true);
    }

    /** 可以填或可以選的一格：有邊線，正在填時邊線變藍、變粗。 */
    static android.graphics.drawable.Drawable box(Context c) {
        GradientDrawable on = round(c, R.color.card, 10), off = round(c, R.color.card, 10);
        on.setStroke(dp(c, 2), c.getColor(R.color.accent));
        off.setStroke(Math.max(1, dp(c, 1)), c.getColor(R.color.edge));
        android.graphics.drawable.StateListDrawable s = new android.graphics.drawable.StateListDrawable();
        s.addState(new int[] {android.R.attr.state_focused}, on);
        s.addState(new int[0], off);
        return s;
    }

    /** 主要動作用藍底白字，其他用灰底藍字：黑字留給輸入框，才分得出哪個能按。一頁只給一個主要動作。至少 48dp 高，手指才點得到。 */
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
        TextView b = icon(link(c, "更新", () -> Updates.now(c, null)), R.drawable.ic_refresh, R.color.accent, false);
        b.setPadding(dp(c, 8), 0, dp(c, 4), 0);
        l.addView(b);
        return l;
    }

    /** 左邊名稱、右邊數字的一行；字放大時名稱在上、數字在下，才不會互相擠。 */
    static LinearLayout pair(Context c, CharSequence name, CharSequence value) {
        if (c.getResources().getConfiguration().fontScale > 1.3f) {
            LinearLayout l = column(c);
            l.setPadding(0, dp(c, 4), 0, dp(c, 4));
            l.addView(note(c, name));
            l.addView(body(c, value));
            return l;
        }
        LinearLayout l = row(c);
        l.setPadding(0, dp(c, 4), 0, dp(c, 4));
        l.addView(note(c, name), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView v = body(c, value);
        v.setGravity(Gravity.END);
        v.setFontFeatureSettings("tnum"); // 數字一樣寬，上下才對得齊
        // 數字先拿它要的寬度，剩下的給名稱；太長時最多六成
        v.setMaxWidth(dp(c, (c.getResources().getConfiguration().screenWidthDp - 60) * 0.6f));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.setMarginStart(dp(c, 12));
        l.addView(v, p);
        return l;
    }

    /** 同上，數字有正負時加顏色；字本身就要說得出賺賠。 */
    static LinearLayout pair(Context c, CharSequence name, CharSequence value, int color) {
        LinearLayout l = pair(c, name, value);
        ((TextView) l.getChildAt(1)).setTextColor(c.getColor(color));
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
        e.setPadding(dp(c, 12), dp(c, 8), dp(c, 12), dp(c, 8));
        e.setBackground(box(c));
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
