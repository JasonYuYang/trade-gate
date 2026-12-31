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

    /** 主要動作用藍底，其他用灰底。至少 48dp 高，手指才點得到。 */
    static TextView button(Context c, CharSequence s, boolean primary, Runnable onClick) {
        TextView t = text(c, s, 15, primary ? R.color.on_accent : R.color.ink);
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(dp(c, 48));
        t.setPadding(dp(c, 14), dp(c, 8), dp(c, 14), dp(c, 8));
        t.setBackground(new RippleDrawable(ColorStateList.valueOf(c.getColor(R.color.line)),
                round(c, primary ? R.color.accent : R.color.btn, 10), null));
        t.setClickable(true);
        t.setFocusable(true);
        t.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override
            public void onInitializeAccessibilityNodeInfo(View host, android.view.accessibility.AccessibilityNodeInfo i) {
                super.onInitializeAccessibilityNodeInfo(host, i);
                i.setClassName(android.widget.Button.class.getName());
            }
        });
        t.setOnClickListener(v -> onClick.run());
        return t;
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
