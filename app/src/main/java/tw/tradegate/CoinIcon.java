package tw.tradegate;

import android.content.Context;
import android.view.View;
import android.widget.ImageView;

import java.util.Locale;

/** 幣種圖示。都是 App 內建的圖（tools/icons），不連網；沒有圖的幣用第一個字母。 */
final class CoinIcon {
    private CoinIcon() {}

    /** @param base 例如 BTC；代號可能是中文 */
    static int id(Context c, String base) {
        String name = base.toLowerCase(Locale.ROOT);
        int id = name.matches("[a-z0-9]+") ? find(c, name) : 0;
        if (id != 0) return id;
        String first = name.isEmpty() ? "" : name.substring(0, 1);
        return first.matches("[a-z0-9]") ? find(c, "letter_" + first) : R.drawable.coin_letter_other;
    }

    private static int find(Context c, String name) {
        return c.getResources().getIdentifier("coin_" + name, "drawable", R.class.getPackage().getName());
    }

    /** 旁邊一定有代號的字，所以報讀時略過圖。 */
    static ImageView view(Context c, String base) {
        ImageView v = new ImageView(c);
        v.setImageResource(id(c, base));
        v.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        int s = Ui.dp(c, 36);
        android.widget.LinearLayout.LayoutParams p = new android.widget.LinearLayout.LayoutParams(s, s);
        p.rightMargin = Ui.dp(c, 12);
        v.setLayoutParams(p);
        return v;
    }
}
