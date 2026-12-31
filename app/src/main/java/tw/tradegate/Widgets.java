package tw.tradegate;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.Layout;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.style.StyleSpan;
import android.util.DisplayMetrics;
import android.util.Log;
import android.util.SizeF;
import android.util.TypedValue;
import android.view.View;
import android.widget.RemoteViews;

import tw.tradegate.core.board.Board;

import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 主畫面小工具：把 Face 排好的東西畫出來。 */
final class Widgets {
    private static final Object LOCK = new Object();

    private Widgets() {}

    static boolean any(Context c) {
        return ids(c, MediumWidget.class).length + ids(c, LargeWidget.class).length > 0;
    }

    private static int[] ids(Context c, Class<?> type) {
        return AppWidgetManager.getInstance(c).getAppWidgetIds(new ComponentName(c, type));
    }

    /** 在背景執行緒呼叫。不丟例外；讀不到資料時畫面會寫出來。一次畫一輪，最後送出的才會是最新的。 */
    static void drawAll(Context c) {
        synchronized (LOCK) {
            int[] medium = ids(c, MediumWidget.class), large = ids(c, LargeWidget.class);
            if (medium.length + large.length == 0) return;
            Face.Source s = source(c);
            for (int id : medium) draw(c, id, s, false);
            for (int id : large) draw(c, id, s, true);
        }
    }

    static Face.Source source(Context c) {
        try {
            App app = App.get(c);
            return new Face.Source(app.board(), app.busyState(), ZoneId.systemDefault(), app.store.lastRun().error,
                    app.clock.now());
        } catch (RuntimeException e) {
            Log.w("trade-gate", "cannot read stored data", e);
            return Face.Source.broken(ZoneId.systemDefault(), System.currentTimeMillis());
        }
    }

    private static void draw(Context c, int id, Face.Source s, boolean large) {
        AppWidgetManager m = AppWidgetManager.getInstance(c);
        try {
            m.updateAppWidget(id, sized(c, id, m.getAppWidgetOptions(id), s, large));
            if (large && Build.VERSION.SDK_INT < 31) m.notifyAppWidgetViewDataChanged(id, R.id.list);
        } catch (RuntimeException e) {
            // 寧可說出錯，也不要停在舊畫面
            Log.w("trade-gate", "cannot draw widget", e);
            try {
                m.updateAppWidget(id, build(c, id, Face.Source.broken(ZoneId.systemDefault(), System.currentTimeMillis()),
                        large, 250, large ? 250 : 110));
            } catch (RuntimeException again) {
                Log.w("trade-gate", "cannot draw error", again);
            }
        }
    }

    /** 直式、橫式的大小不同，各排一份，由桌面挑。 */
    private static RemoteViews sized(Context c, int id, Bundle o, Face.Source s, boolean large) {
        if (Build.VERSION.SDK_INT >= 31) {
            ArrayList<SizeF> sizes = o.getParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES);
            if (sizes != null && !sizes.isEmpty()) {
                Map<SizeF, RemoteViews> map = new HashMap<>();
                for (SizeF z : sizes) map.put(z, build(c, id, s, large, z.getWidth(), z.getHeight()));
                return new RemoteViews(map);
            }
        }
        RemoteViews port = build(c, id, s, large, o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH),
                o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT));
        RemoteViews land = build(c, id, s, large, o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH),
                o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT));
        return new RemoteViews(land, port);
    }

    /** @param w,h 小工具大小（dp）；桌面還沒說就傳 0，用最小尺寸排 */
    static RemoteViews build(Context c, int id, Face.Source s, boolean large, float w, float h) {
        if (w <= 0) w = 250;
        if (h <= 0) h = large ? 250 : 110;
        Face.Measure m = measure(c);
        Face.Layout l = large ? Face.large(s, w, h, m) : Face.medium(s, w, h, m);
        RemoteViews rv = new RemoteViews(c.getPackageName(), R.layout.widget);
        rv.setOnClickPendingIntent(android.R.id.background, open(c, null));
        rv.setOnClickPendingIntent(R.id.refresh, PendingIntent.getBroadcast(c, 0,
                new Intent(c, EventReceiver.class).setAction(Updates.ACTION_REFRESH),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
        lines(c, rv, R.id.head, l.head, l.k, m);
        lines(c, rv, R.id.counts, l.counts, l.k, m);
        lines(c, rv, R.id.foot, l.foot, l.k, m);
        lines(c, rv, R.id.body, l.message, l.k, m);
        boolean list = large && l.message.isEmpty();
        rv.setViewVisibility(R.id.list, list ? View.VISIBLE : View.GONE);
        rv.setViewVisibility(R.id.body, list ? View.GONE : View.VISIBLE);
        // 有走勢和價格時才需要欄名
        rv.setViewVisibility(R.id.cols, list && fresh(s) && !big(c) && w >= TREND_WIDTH ? View.VISIBLE : View.GONE);
        if (list) {
            list(c, rv, id, s, w);
            return rv;
        }
        int pad = px(c, l.rowPad);
        for (int i = 0; i < l.rows.size(); i++) {
            RemoteViews row = new RemoteViews(c.getPackageName(), R.layout.row);
            lines(c, row, R.id.row, l.rowLines.get(i), l.k, m);
            row.setViewPadding(R.id.row, 0, pad, 0, pad);
            row.setOnClickPendingIntent(R.id.row, open(c, l.rows.get(i).symbol()));
            rv.addView(R.id.body, row);
        }
        for (Face.Line line : l.more) rv.addView(R.id.body, line(c, line, l.k, m));
        return rv;
    }

    static boolean fresh(Face.Source s) {
        return s.board != null && s.board.freshness == Board.Freshness.FRESH;
    }

    private static void list(Context c, RemoteViews rv, int id, Face.Source s, float w) {
        // 清單裡每一行共用一個，再由各行補上是哪個幣；系統要補資料，所以只能是可變的。目標是寫死的
        rv.setPendingIntentTemplate(R.id.list, PendingIntent.getActivity(c, 1, main(c),
                PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0)));
        if (Build.VERSION.SDK_INT >= 31) {
            RemoteViews.RemoteCollectionItems.Builder items = new RemoteViews.RemoteCollectionItems.Builder()
                    .setViewTypeCount(1).setHasStableIds(false);
            long i = 0;
            for (Board.Row r : Face.list(s)) items.addItem(i++, item(c, r, fresh(s), w));
            rv.setRemoteAdapter(R.id.list, items.build());
        } else {
            // 寬度寫進 data，不同小工具、不同寬度才會各有一份
            rv.setRemoteAdapter(R.id.list, new Intent(c, ListService.class)
                    .setData(Uri.parse("tradegate:list/" + id + "/" + Math.round(w))));
        }
    }

    /** 比這窄就不畫走勢，把位置留給字。 */
    private static final float TREND_WIDTH = 300;

    private static boolean big(Context c) {
        return c.getResources().getConfiguration().fontScale >= 1.3f;
    }

    static RemoteViews item(Context c, Board.Row r, boolean fresh, float width) {
        Tile t = Tile.of(r, fresh);
        // 字放大時，結論和價格改放在代號下面，才不會把代號擠掉
        boolean big = big(c);
        RemoteViews v = new RemoteViews(c.getPackageName(), big ? R.layout.tile_big : R.layout.tile);
        v.setImageViewResource(R.id.icon, CoinIcon.id(c, t.base()));
        v.setTextViewText(R.id.name, t.base());
        v.setTextViewText(R.id.price, t.price());
        v.setViewVisibility(R.id.price, t.price() == null ? View.GONE : View.VISIBLE);
        if (!big) trend(c, v, width >= TREND_WIDTH ? t.trend() : null, fresh);
        pill(v, R.id.pill_long, t, Tile.Kind.LONG);
        pill(v, R.id.pill_short, t, Tile.Kind.SHORT);
        pill(v, R.id.pill_act, t, Tile.Kind.ACT);
        pill(v, R.id.pill_calm, t, Tile.Kind.CALM);
        v.removeAllViews(R.id.lines);
        for (Tile.Text x : t.lines()) {
            RemoteViews line = new RemoteViews(c.getPackageName(), x.warn() ? R.layout.tile_warn : R.layout.tile_note);
            line.setTextViewText(R.id.t, x.words());
            v.addView(R.id.lines, line);
        }
        v.setOnClickFillInIntent(R.id.item, new Intent().putExtra(MainActivity.EXTRA_SYMBOL, r.symbol()));
        return v;
    }

    /** 舊資料只畫灰線，不寫漲跌：和價格一樣，這裡沒有地方寫它是幾點的。 */
    private static void trend(Context c, RemoteViews v, Trend t, boolean fresh) {
        v.setViewVisibility(R.id.trend, t == null ? View.GONE : View.VISIBLE);
        if (t == null) return;
        int on = !fresh ? R.id.spark_old : t.up() ? R.id.spark_up : R.id.spark_down;
        for (int id : new int[] {R.id.spark_up, R.id.spark_down, R.id.spark_old}) v.setViewVisibility(id, id == on ? View.VISIBLE : View.GONE);
        v.setImageViewBitmap(on, t.draw(Math.min(2, c.getResources().getDisplayMetrics().density)));
        int text = t.up() ? R.id.change_up : R.id.change_down;
        for (int id : new int[] {R.id.change_up, R.id.change_down}) v.setViewVisibility(id, fresh && id == text ? View.VISIBLE : View.GONE);
        v.setTextViewText(text, t.words());
        v.setContentDescription(text, "近 30 天 " + t.words());
    }

    /** 每種顏色各有一塊，只顯示一塊：顏色寫在版面裡，切換深淺色才會跟著變。 */
    private static void pill(RemoteViews v, int id, Tile t, Tile.Kind kind) {
        v.setViewVisibility(id, t.kind() == kind ? View.VISIBLE : View.GONE);
        v.setTextViewText(id, t.pill());
    }

    /** 清單裡只有一句話的一行（讀取中、讀不到）。 */
    static RemoteViews itemText(Context c, String text) {
        Face.Measure m = measure(c);
        RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.item);
        v.removeAllViews(R.id.lines);
        v.addView(R.id.lines, text(c, new Face.Seg(text, Face.Tone.WARN, false, 14), 1, 0, 0, m));
        v.setOnClickFillInIntent(R.id.item, new Intent());
        return v;
    }

    // ---- 點擊 ----

    private static Intent main(Context c) {
        // CLEAR_TOP：已經開著另一個幣時重開一頁，不會疊很多頁，也不會停在舊的幣
        return new Intent(c, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
    }

    /** @param symbol null 表示只開 App */
    private static PendingIntent open(Context c, String symbol) {
        Intent i = main(c);
        // 比對 PendingIntent 時不看 extra，要靠 data 分開；代號可能是中文，由 Uri 編碼
        if (symbol != null) {
            i.setData(new Uri.Builder().scheme("tradegate").authority("coin").appendPath(symbol).build())
                    .putExtra(MainActivity.EXTRA_SYMBOL, symbol);
        }
        return PendingIntent.getActivity(c, 0, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    // ---- 文字 ----

    private static void lines(Context c, RemoteViews rv, int box, List<Face.Line> lines, float k, Face.Measure m) {
        rv.removeAllViews(box); // 同一個畫面會被重複套用
        for (Face.Line l : lines) rv.addView(box, line(c, l, k, m));
    }

    private static RemoteViews line(Context c, Face.Line l, float k, Face.Measure m) {
        RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.line);
        v.removeAllViews(R.id.line);
        for (int i = 0; i < l.pieces.size(); i++) {
            Face.Piece p = l.pieces.get(i);
            // 只有後面還有東西時才需要對齊
            float extra = i + 1 < l.pieces.size() ? Math.max(0, p.min - p.width(m, k)) + Face.GAP : 0;
            if (p.icon != null) v.addView(R.id.line, icon(c, p.icon, Face.icon(m, k)));
            for (int j = 0; j < p.segs.size(); j++) {
                v.addView(R.id.line, text(c, p.segs.get(j), k, 0, j + 1 < p.segs.size() ? 0 : extra, m));
            }
        }
        return v;
    }

    /** 用 App 內建的圖，只傳編號：幣多的時候，傳整張圖會超過系統一次能送的大小。 */
    private static RemoteViews icon(Context c, String base, float size) {
        RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.t_icon);
        v.setImageViewResource(R.id.t, CoinIcon.id(c, base));
        int s = px(c, size), gap = px(c, Face.ICON_GAP);
        v.setInt(R.id.t, "setMaxHeight", s);
        v.setInt(R.id.t, "setMaxWidth", s + gap);
        v.setViewPadding(R.id.t, 0, 0, gap, 0);
        return v;
    }

    /**
     * 每種顏色一個版面，不在程式裡指定色碼：手機切換深淺色時，桌面自己就會換成對的顏色。
     * 字級用 dp：大小已經照使用者的字體算過，折行也是照這個大小排的。
     */
    private static RemoteViews text(Context c, Face.Seg s, float k, float left, float right, Face.Measure m) {
        RemoteViews t = new RemoteViews(c.getPackageName(), layout(s.tone));
        CharSequence text = s.text;
        if (s.bold) {
            SpannableString b = new SpannableString(s.text);
            b.setSpan(new StyleSpan(Typeface.BOLD), 0, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            text = b;
        }
        t.setTextViewText(R.id.t, text);
        t.setTextViewTextSize(R.id.t, TypedValue.COMPLEX_UNIT_DIP, Face.size(s, m, k));
        t.setViewPadding(R.id.t, px(c, left), 0, px(c, right), 0);
        return t;
    }

    private static int layout(Face.Tone t) {
        switch (t) {
            case INK: return R.layout.t_ink;
            case OLD: return R.layout.t_old;
            case WARN: return R.layout.t_warn;
            case UP: return R.layout.t_up;
            case DOWN: return R.layout.t_down;
            default: return R.layout.t_sub;
        }
    }

    private static int px(Context c, float dp) {
        return (int) (dp * c.getResources().getDisplayMetrics().density);
    }

    static Face.Measure measure(Context c) {
        DisplayMetrics dm = c.getResources().getDisplayMetrics();
        TextPaint paint = new TextPaint(TextPaint.ANTI_ALIAS_FLAG);
        return new Face.Measure() {
            private TextPaint paint(float size, boolean bold) {
                paint.setTextSize(size * dm.density);
                paint.setTypeface(bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
                return paint;
            }

            @Override
            public float dp(float sp) {
                return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, dm) / dm.density;
            }

            @Override
            public float width(String s, float size, boolean bold) {
                return (float) Math.ceil(Layout.getDesiredWidth(s, paint(size, bold)) + 1) / dm.density;
            }

            @Override
            public float height(String s, float size, boolean bold, float room) {
                StaticLayout.Builder b = StaticLayout.Builder
                        .obtain(s, 0, s.length(), paint(size, bold), Math.max(1, (int) (room * dm.density)))
                        .setIncludePad(false);
                if (Build.VERSION.SDK_INT >= 28) b.setUseLineSpacingFromFallbacks(true);
                return (b.build().getHeight() + 1) / dm.density;
            }
        };
    }
}
