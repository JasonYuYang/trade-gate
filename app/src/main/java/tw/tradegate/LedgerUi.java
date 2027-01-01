package tw.tradegate;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.app.TimePickerDialog;
import android.content.Context;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.text.format.DateFormat;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import tw.tradegate.core.ledger.LedgerException;
import tw.tradegate.core.ledger.LedgerWords;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

/** 帳本三頁共用的元件，和「存檔、通知小工具」這個動作。 */
final class LedgerUi {
    static final String SAVE_FAILED = "沒有存成功。請確認手機還有空間，再試一次";

    private LedgerUi() {}

    /** 改帳本，成功就通知小工具和其他頁。在背景執行緒呼叫。回傳失敗的原因；成功是 null。 */
    static String change(Context c, Runnable work) {
        String error = attempt(work);
        if (error == null) redraw(c);
        return error;
    }

    /** 跑一段會丟例外的帳本動作，換成給使用者看的話。 */
    static String attempt(Runnable work) {
        try {
            work.run();
            return null;
        } catch (LedgerException e) {
            return LedgerWords.error(e.code);
        } catch (RuntimeException e) {
            android.util.Log.w("trade-gate", "ledger change failed", e);
            return SAVE_FAILED;
        }
    }

    /** 已經存好了，重畫失敗不能說成沒存。 */
    static void redraw(Context c) {
        try {
            Updates.redraw(c);
        } catch (RuntimeException e) {
            android.util.Log.w("trade-gate", "redraw failed", e);
        }
    }

    /** 賺賠的顏色。 */
    static int tone(int sign) {
        return sign > 0 ? R.color.up : sign < 0 ? R.color.down : R.color.ink;
    }

    /** 賺賠：紅綠之外，文字本身就有 ▲▼ 和「賺／賠」。 */
    static TextView result(Context c, String text, int sign) {
        return Ui.text(c, text, 15, tone(sign));
    }

    /** 並排的按鈕；字體放大時改成直排，免得字被擠成好幾行。 */
    static LinearLayout buttons(Context c, View... all) {
        boolean column = c.getResources().getConfiguration().fontScale > 1.3f;
        LinearLayout l = column ? Ui.column(c) : new LinearLayout(c);
        for (int i = 0; i < all.length; i++) {
            LinearLayout.LayoutParams p = column ? Ui.gap(c, i == 0 ? 0 : 8)
                    : new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1);
            if (!column && i > 0) p.setMarginStart(Ui.dp(c, 8));
            l.addView(all[i], p);
        }
        return l;
    }

    /** 名稱在上、輸入框在下，放大字體也不會擠。error 是 null 就不顯示。 */
    static EditText field(LinearLayout to, String label, String value, boolean number, String error, Consumer<String> onChange) {
        Context c = to.getContext();
        TextView name = Ui.note(c, label);
        to.addView(name, Ui.gap(c, to.getChildCount() == 0 ? 0 : 12));
        EditText e = Ui.input(c, "", InputType.TYPE_CLASS_TEXT);
        // 只換鍵盤、不換過濾器：數字鍵盤的過濾器會把貼上的逗號和全形數字吃掉
        if (number) e.setRawInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        e.setText(value);
        e.setContentDescription(label);
        e.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {}

            @Override
            public void afterTextChanged(Editable s) {
                onChange.accept(s.toString());
            }
        });
        to.addView(e, Ui.gap(c, 4));
        error(to, error);
        return e;
    }

    static void error(LinearLayout to, String error) {
        if (error != null) to.addView(Ui.warn(to.getContext(), "⚠ " + error), Ui.gap(to.getContext(), 2));
    }

    /** 按下去跳出選單的一格，外框和輸入框一樣。 */
    static TextView picker(Context c, String value, Runnable onClick) {
        TextView b = Ui.opener(c, value, false, onClick);
        b.setTextSize(16);
        b.setTextColor(c.getColor(R.color.ink));
        b.setPadding(Ui.dp(c, 12), Ui.dp(c, 8), Ui.dp(c, 12), Ui.dp(c, 8));
        b.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(c.getColor(R.color.line)), Ui.box(c), null));
        return b;
    }

    /** 選日期和時間；null 是「現在」。不能選未來。 */
    static void time(Activity c, LinearLayout to, String label, Long value, String error, Consumer<Long> set) {
        long now = App.get(c).clock.now();
        ZoneId zone = ZoneId.systemDefault();
        to.addView(Ui.note(c, label), Ui.gap(c, 12));
        String text = value == null ? "現在" : LedgerWords.when(value, now, zone);
        TextView b = picker(c, text, () -> pickTime(c, zone, value == null ? now : value, set));
        b.setContentDescription(label + "：" + text);
        to.addView(b, Ui.gap(c, 4));
        if (value != null) to.addView(Ui.link(c, "改回現在", () -> set.accept(null)), Ui.gap(c, 6));
        error(to, error);
    }

    private static void pickTime(Activity c, ZoneId zone, long from, Consumer<Long> then) {
        ZonedDateTime z = Instant.ofEpochMilli(from).atZone(zone);
        DatePickerDialog d = new DatePickerDialog(c, (v, y, m, day) -> new TimePickerDialog(c, (w, h, min) -> {
            long picked = ZonedDateTime.of(LocalDate.of(y, m + 1, day), LocalTime.of(h, min), zone).toInstant().toEpochMilli();
            if (picked > App.get(c).clock.now()) Toast.makeText(c, "時間不能在未來", Toast.LENGTH_LONG).show();
            else then.accept(picked);
        }, z.getHour(), z.getMinute(), DateFormat.is24HourFormat(c)).show(), z.getYear(), z.getMonthValue() - 1, z.getDayOfMonth());
        d.getDatePicker().setMaxDate(App.get(c).clock.now());
        d.show();
    }

    /** 同上，附名稱和錯誤。 */
    static void choice(LinearLayout to, String label, String value, String[] options, String error, IntConsumer onPick) {
        Activity c = (Activity) to.getContext();
        to.addView(Ui.note(c, label), Ui.gap(c, to.getChildCount() == 0 ? 0 : 12));
        View b = picker(c, value, () -> new AlertDialog.Builder(c).setTitle(label)
                .setItems(options, (d, i) -> onPick.accept(i)).show());
        b.setContentDescription(label + "：" + value);
        to.addView(b, Ui.gap(c, 4));
        error(to, error);
    }

    /** 存之前的確認：⚠ 開頭的句子用警告色，其他是結果。 */
    static void asked(LinearLayout to, String text) {
        boolean first = true;
        for (String s : text.split("\n")) {
            to.addView(s.startsWith("⚠") ? Ui.warn(to.getContext(), s) : Ui.body(to.getContext(), s), Ui.gap(to.getContext(), first ? 0 : 4));
            first = false;
        }
    }
}
