package tw.tradegate;

import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;

/** 說明：數字的意思、弱點、過去的結果、資料來源。 */
public class HelpActivity extends BaseActivity {
    @Override
    protected String title() {
        return "說明";
    }

    @Override
    protected void onDataChanged() {
        // 都是固定的文字，不用重組
    }

    @Override
    protected void build() {
        content.removeAllViews();
        for (HelpText.Section s : HelpText.ALL) {
            LinearLayout c = Ui.card(this);
            c.addView(Ui.heading(this, s.title()));
            for (int i = 0; i < s.lines().size(); i++) {
                c.addView(Ui.body(this, term(s.lines().get(i))), Ui.gap(this, 8));
                if (i + 1 == s.rowsAfter()) for (List<String> row : s.table()) c.addView(row(row, row == s.table().get(0)));
            }
            content.addView(c, Ui.gap(this, 10));
        }
    }

    /** 「名稱：說明」的名稱加粗，才找得到要查的那個詞。太長的是句子，不是名稱。 */
    private static CharSequence term(String line) {
        int end = line.indexOf('：');
        if (end < 1 || end > 14 || end == line.length() - 1) return line;
        android.text.SpannableString s = new android.text.SpannableString(line);
        s.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD), 0, end, 0);
        return s;
    }

    private LinearLayout row(List<String> cells, boolean head) {
        LinearLayout r = Ui.row(this);
        r.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 6));
        r.setFocusable(true); // 報讀時一次念一整列
        for (String s : cells) {
            TextView t = head ? Ui.note(this, s) : Ui.body(this, s);
            t.setGravity(Gravity.END);
            r.addView(t, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        }
        return r;
    }
}
