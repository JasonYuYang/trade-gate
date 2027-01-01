package tw.tradegate;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.widget.CheckBox;
import android.widget.LinearLayout;

import org.json.JSONArray;
import org.json.JSONException;

import tw.tradegate.core.board.Words;
import tw.tradegate.core.ledger.ImportReport;
import tw.tradegate.core.ledger.Ledger;
import tw.tradegate.core.ledger.LedgerException;
import tw.tradegate.core.ledger.LedgerWords;
import tw.tradegate.core.watch.Watchlist;
import tw.tradegate.core.Holding;
import tw.tradegate.rules.CoinRules;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** 帳本的匯出、匯入，和壞掉的存檔。檔案都由使用者用系統的選擇器決定放哪裡。 */
public class TransferActivity extends BaseActivity {
    /** 一筆大約 600 個位元組，5 MB 夠放八千筆；再大就不像帳本。 */
    static final int MAX_BYTES = 5_000_000;
    private static final int JSON = 1, CSV = 2, IMPORT = 3, BACKUP = 4;

    private static final class Backups {
        List<String> keys = new ArrayList<>();
        String error;
    }

    /** 檢查過、等使用者確認的檔案。 */
    static final class Incoming {
        String text, error;
        ImportReport report;
        /** 檔案裡觀察清單的幣；沒有或看不懂是 null。 */
        JSONArray coins;
    }

    /** 讀檔失敗的原因，直接給使用者看。 */
    static final class FileProblem extends Exception {
        FileProblem(String message) {
            super(message);
        }
    }

    private Uri picked;
    private Incoming incoming;
    private boolean takeList, working;
    private String backupKey;
    /** 上一個動作的結果。 */
    private ArrayList<String> messages = new ArrayList<>();
    private boolean failed;
    private int loads;

    @Override
    protected Class<?> section() {
        return LedgerActivity.class;
    }

    @Override
    protected String title() {
        return "匯出、匯入";
    }

    @Override
    @SuppressWarnings("deprecation")
    protected void onCreate(Bundle state) {
        if (state != null) {
            picked = state.getParcelable("picked");
            takeList = state.getBoolean("takeList");
            backupKey = state.getString("backupKey");
            messages = state.getStringArrayList("messages");
            failed = state.getBoolean("failed");
        }
        super.onCreate(state);
        if (picked != null) preview();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putParcelable("picked", picked);
        out.putBoolean("takeList", takeList);
        out.putString("backupKey", backupKey);
        out.putStringArrayList("messages", messages);
        out.putBoolean("failed", failed);
    }

    @Override
    protected void build() {
        int id = ++loads;
        Ledger l = App.get(this).ledger();
        load(() -> {
            Backups b = new Backups();
            b.error = LedgerUi.attempt(() -> b.keys = l.brokenBackups());
            return b;
        }, b -> {
            if (id == loads) show(b);
        });
    }

    private void show(Backups b) {
        content.removeAllViews();
        if (!messages.isEmpty()) {
            LinearLayout c = Ui.card(this);
            for (String m : messages) c.addView(failed ? Ui.warn(this, m) : Ui.body(this, m));
            content.addView(c, Ui.gap(this, 8));
        }
        if (b.error != null) {
            content.addView(Ui.warn(this, b.error), Ui.gap(this, 8));
            return;
        }
        if (picked != null) {
            content.addView(preview(incoming), Ui.gap(this, 8));
            return;
        }
        LinearLayout out = Ui.card(this);
        out.addView(Ui.heading(this, "匯出"));
        out.addView(Ui.note(this, "帳本只存在這支手機，換手機或重裝前請先匯出。檔案裡有你的總資金和每一筆單。"), Ui.gap(this, 4));
        out.addView(Ui.button(this, "匯出 JSON（可以再匯入）", true, () -> create(JSON, "application/json", "json")), Ui.gap(this, 10));
        out.addView(Ui.note(this, "含觀察清單，不含設定裡的總資金和風險。"), Ui.gap(this, 4));
        out.addView(Ui.button(this, "匯出 CSV（給試算表看）", false, () -> create(CSV, "text/csv", "csv")), Ui.gap(this, 10));
        out.addView(Ui.note(this, "CSV 不含避險空單；要完整備份請用 JSON。"), Ui.gap(this, 4));
        content.addView(out, Ui.gap(this, 8));

        LinearLayout in = Ui.card(this);
        in.addView(Ui.heading(this, "匯入"));
        in.addView(Ui.note(this, "選以前匯出的 JSON。會先給你看結果，按確定才寫入。手機上原有的單不會被蓋掉。"), Ui.gap(this, 4));
        in.addView(Ui.button(this, "選檔案", false, () -> pick(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), IMPORT)), Ui.gap(this, 10));
        content.addView(in, Ui.gap(this, 10));

        if (b.keys.isEmpty()) return;
        LinearLayout k = Ui.card(this);
        k.addView(Ui.heading(this, "壞掉的存檔"));
        k.addView(Ui.note(this, "這些是讀不懂的原文，留著沒有刪。可以匯出來保存。"), Ui.gap(this, 4));
        for (int i = 0; i < b.keys.size(); i++) {
            String key = b.keys.get(i);
            k.addView(Ui.button(this, "匯出第 " + (i + 1) + " 份原文", false, () -> {
                backupKey = key;
                create(BACKUP, "text/plain", "broken.txt");
            }), Ui.gap(this, 8));
        }
        content.addView(k, Ui.gap(this, 10));
    }

    // ---- 選檔案 ----

    private void create(int what, String type, String ending) {
        String day = DateTimeFormatter.ofPattern("yyyyMMdd-HHmm")
                .format(Instant.ofEpochMilli(App.get(this).clock.now()).atZone(ZoneId.systemDefault()));
        pick(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(type)
                .putExtra(Intent.EXTRA_TITLE, "trade-gate-" + day + "." + ending), what);
    }

    private void pick(Intent i, int what) {
        if (working) return;
        try {
            startActivityForResult(i, what);
        } catch (ActivityNotFoundException e) {
            say(true, List.of("這支手機沒有可以選檔案的程式"));
        }
    }

    @Override
    protected void onActivityResult(int what, int result, Intent data) {
        super.onActivityResult(what, result, data);
        if (result != RESULT_OK || data == null || data.getData() == null) return;
        Uri to = data.getData();
        if (what == IMPORT) {
            picked = to;
            incoming = null;
            takeList = false;
            messages = new ArrayList<>();
            build();
            preview();
            return;
        }
        App app = App.get(this);
        String key = backupKey;
        working = true;
        load(() -> export(app, what, key, to), error -> {
            working = false;
            say(error != null, List.of(error != null ? error : "已匯出。"));
        });
    }

    private void say(boolean bad, List<String> all) {
        failed = bad;
        messages = new ArrayList<>(all);
        build();
        scroll.scrollTo(0, 0);
    }

    private String export(App app, int what, String key, Uri to) {
        String text;
        try {
            text = what == JSON ? app.ledger().exportJson(app.watchlist().exportJson().toString())
                    : what == CSV ? app.ledger().exportCsv() : app.ledger().brokenText(key);
        } catch (LedgerException e) {
            return LedgerWords.error(e.code);
        } catch (RuntimeException e) {
            return "讀不到帳本，沒有匯出";
        }
        if (text == null) return "這份備份已經不在了";
        try (OutputStream out = getContentResolver().openOutputStream(to, "wt")) {
            if (out == null) throw new IOException("no stream");
            out.write(text.getBytes(StandardCharsets.UTF_8));
            return null;
        } catch (IOException | RuntimeException e) { // 選到的雲端硬碟程式可能丟任何例外
            android.util.Log.w("trade-gate", "export failed", e);
            return "沒有匯出成功，檔案可能不完整。請換個位置再試一次";
        }
    }

    // ---- 匯入 ----

    /** 旋轉畫面後會重新讀一次檔案。 */
    private void preview() {
        App app = App.get(this);
        Uri from = picked;
        load(() -> {
            try (InputStream in = getContentResolver().openInputStream(from)) {
                if (in == null) throw new IOException("no stream");
                return check(app.ledger(), readText(in));
            } catch (FileProblem e) {
                return problem(e.getMessage());
            } catch (IOException | RuntimeException e) {
                android.util.Log.w("trade-gate", "import read failed", e);
                return problem("讀不到這個檔案，請再選一次");
            }
        }, r -> {
            if (!from.equals(picked)) return;
            incoming = r;
            build();
        });
    }

    private static Incoming problem(String text) {
        Incoming r = new Incoming();
        r.error = text;
        return r;
    }

    /** 超過上限就停，不會把整個大檔案讀進記憶體；不是 UTF-8 也不收，免得備註變亂碼。 */
    static String readText(InputStream in) throws IOException, FileProblem {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[16_384];
        for (int n; (n = in.read(buf)) > 0; ) {
            out.write(buf, 0, n);
            if (out.size() > MAX_BYTES) throw new FileProblem("檔案太大（上限 5 MB），不像帳本");
        }
        try {
            return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(out.toByteArray())).toString();
        } catch (CharacterCodingException e) {
            throw new FileProblem(LedgerWords.importError(LedgerException.Code.BAD_FILE));
        }
    }

    static Incoming check(Ledger l, String text) {
        Incoming r = new Incoming();
        try {
            r.report = l.previewImport(text);
            r.text = text;
            if (r.report.watchlist != null) r.coins = new JSONArray(r.report.watchlist);
        } catch (LedgerException e) {
            r.error = LedgerWords.importError(e.code);
        } catch (JSONException | StackOverflowError e) {
            r.coins = null; // 帳本沒問題，只是清單看不懂；照樣可以匯入單
        }
        return r;
    }

    private LinearLayout preview(Incoming r) {
        LinearLayout c = Ui.card(this);
        c.addView(Ui.heading(this, "匯入前先看一下"));
        if (r == null) {
            c.addView(Ui.note(this, "讀取中…"), Ui.gap(this, 6));
        } else if (r.error != null) {
            c.addView(Ui.warn(this, r.error), Ui.gap(this, 6));
        } else {
            for (String s : LedgerWords.report(r.report, false)) c.addView(Ui.body(this, s), Ui.gap(this, 4));
            if (r.coins != null) {
                CheckBox b = new CheckBox(this);
                b.setText("觀察清單也換成檔案裡的 " + r.coins.length() + " 個幣。現在的清單會被取代，有持倉的幣會留著。");
                b.setTextSize(15);
                b.setTextColor(getColor(R.color.ink));
                b.setMinHeight(Ui.dp(this, 48));
                b.setChecked(takeList);
                b.setOnCheckedChangeListener((v, on) -> takeList = on);
                c.addView(b, Ui.gap(this, 10));
            }
            c.addView(Ui.button(this, working ? "匯入中…" : "確定匯入", true, this::confirm), Ui.gap(this, 12));
        }
        c.addView(Ui.button(this, "取消", false, () -> {
            if (working) return;
            picked = null;
            incoming = null;
            build();
        }), Ui.gap(this, 8));
        return c;
    }

    private void confirm() {
        if (working || incoming == null || incoming.report == null) return;
        working = true;
        Incoming r = incoming;
        boolean list = takeList;
        build();
        App app = App.get(this);
        load(() -> {
            List<String> out = new ArrayList<>();
            String error = LedgerUi.attempt(() -> out.addAll(LedgerWords.report(app.ledger().importJson(r.text), true)));
            if (error != null) return List.of("", error);
            String listError = LedgerUi.attempt(() -> out.addAll(updateList(app, list ? r.coins : null)));
            if (listError != null) out.add("單已經匯入，但觀察清單沒有存成功");
            LedgerUi.redraw(this);
            return out;
        }, out -> {
            working = false;
            picked = null;
            incoming = null;
            boolean bad = out.get(0).isEmpty();
            say(bad, bad ? out.subList(1, out.size()) : out);
            if (!bad) Updates.now(this, null); // 新的幣要下載資料
        });
    }

    /**
     * 換清單（fragment 是 null 就不換），再確定每個有持倉的幣都在清單裡：不在的話不會下載資料，也就不會提醒移止損。
     *
     * @return 要告訴使用者的話
     */
    static List<String> updateList(App app, JSONArray fragment) {
        List<String> out = new ArrayList<>();
        Watchlist w = app.watchlist();
        Set<String> held = new LinkedHashSet<>();
        for (Holding h : app.ledger().holdings()) held.add(h.symbol);
        held.addAll(app.ledger().exposures().keySet());
        if (fragment != null) {
            Watchlist.Imported i = w.importJson(fragment, held);
            if (!i.ok) out.add("檔案裡的觀察清單看不懂，清單沒有動");
            else out.add("觀察清單已換成檔案裡的。");
            if (i.ok && !i.keptHeld.isEmpty()) out.add("有持倉所以留著：" + names(i.keptHeld));
            if (i.ok && !i.rejected.isEmpty()) out.add("沒有加入：" + names(i.rejected));
        }
        Set<String> all = new LinkedHashSet<>(w.symbols());
        List<String> missing = new ArrayList<>(held);
        missing.removeAll(all);
        if (missing.isEmpty()) return out;
        all.addAll(missing);
        if (all.size() <= CoinRules.MAX_COINS && w.importJson(new JSONArray(all), all).ok && w.symbols().containsAll(missing)) {
            out.add("有持倉，已加到觀察清單最後面：" + names(missing));
        } else {
            out.add("有持倉但不在觀察清單，不會提醒移止損，請自己加回去：" + names(missing));
        }
        return out;
    }

    private static String names(List<String> symbols) {
        StringBuilder b = new StringBuilder();
        for (String s : symbols.subList(0, Math.min(CoinRules.MAX_COINS, symbols.size()))) {
            b.append(b.length() == 0 ? "" : "、").append(Words.base(s.length() > 40 ? s.substring(0, 40) : s));
        }
        if (symbols.size() > CoinRules.MAX_COINS) b.append(" 等 ").append(symbols.size()).append(" 個");
        return b.toString();
    }
}
