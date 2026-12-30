package tw.tradegate;

import android.app.Activity;
import android.appwidget.AppWidgetHostView;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.os.Build;
import android.os.Looper;
import android.text.Layout;
import android.util.SizeF;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.HorizontalScrollView;
import android.widget.ListAdapter;
import android.widget.RemoteViews;
import android.widget.RemoteViewsService.RemoteViewsFactory;
import android.widget.ScrollView;
import android.widget.TextView;

import org.robolectric.Robolectric;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.android.controller.ActivityController;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * 在 JVM 裡把小工具或畫面畫成 PNG，並檢查有沒有截字。圖檔在 {@code app/build/shots/}。
 *
 * <p>要配 RobolectricTestRunner。排版和字型是真的 Android 程式碼；和真的桌面仍不同：
 * 沒有系統列、沒有桌面的內距和圓角裁切、軟體繪圖不畫陰影，字型是 Roboto 與 Noto Sans CJK，不是各家手機的字型。
 */
final class Shots {
    /** 每 dp 兩個像素。 */
    private static final float DENSITY = 2f;
    private static final int MAX_HEIGHT = (int) (12_000 * DENSITY);
    /** 進位造成的誤差不算截字。 */
    private static final int SLACK = 1;

    final File png;
    /** 空的代表沒找到截字。 */
    final List<String> problems;
    final View root;

    private Shots(File png, List<String> problems, View root) {
        this.png = png;
        this.problems = problems;
        this.root = root;
    }

    /**
     * 畫小工具。{@code views} 會在語言、深淺色、字體大小都設好之後才被呼叫。
     * 寬高是小工具實際拿到的大小。
     */
    static Shots widget(String name, int widthDp, int heightDp, boolean night, float fontScale,
                        Function<Context, RemoteViews> views) {
        return widget(name, widthDp, heightDp, night, fontScale, views, 0, null);
    }

    /**
     * 同上，另外把 {@code listId} 的清單內容換成 {@code rows} 給的每一列。
     * JVM 裡沒有桌面去連 RemoteViewsService，所以用 setRemoteAdapter(Intent) 的清單要走這裡。
     */
    static Shots widget(String name, int widthDp, int heightDp, boolean night, float fontScale,
                        Function<Context, RemoteViews> views, int listId, RemoteViewsFactory rows) {
        Context context = configure(night, fontScale);
        RemoteViews remote = views.apply(context);
        AppWidgetHostView host = new AppWidgetHostView(context);
        // apply 會用 RemoteViews 自己的過濾器，用了小工具不准用的元件會直接丟例外
        View content = apply(remote, context, host, new SizeF(widthDp, heightDp));
        host.addView(content);
        if (rows != null) {
            AbsListView list = content.findViewById(listId);
            list.setAdapter(adapter(context, rows));
        }
        layout(host, px(widthDp), px(heightDp));
        return shoot(name, host, night);
    }

    /**
     * 畫整個 Activity，高度會加到內容不用捲動為止。
     *
     * @param prepare 截圖前要做的事，例如填欄位、按按鈕；可為 null
     */
    static <A extends Activity> Shots activity(String name, Class<A> type, Intent intent, int widthDp, int heightDp,
                                               boolean night, float fontScale, Consumer<A> prepare) {
        configure(night, fontScale);
        RuntimeEnvironment.setQualifiers(String.format(Locale.ROOT, "+w%ddp-h%ddp", widthDp, heightDp));
        try (ActivityController<A> controller = Robolectric.buildActivity(type, intent).setup()) {
            if (prepare != null) prepare.accept(controller.get());
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            View decor = controller.get().getWindow().getDecorView();
            int height = px(heightDp);
            layout(decor, px(widthDp), height);
            for (int more; height < MAX_HEIGHT && (more = hiddenBelow(decor)) > 0; ) {
                height = Math.min(MAX_HEIGHT, height + more);
                layout(decor, px(widthDp), height);
            }
            return shoot(name, decor, night);
        }
    }

    /** 每個看得到的文字：被省略、比元件高或寬、超出上層、和別的文字重疊。 */
    static List<String> problems(View root) {
        List<String> found = new ArrayList<>();
        List<TextView> texts = new ArrayList<>();
        collect(root, texts);
        List<List<Rect>> lines = new ArrayList<>();
        for (TextView t : texts) lines.add(check(t, root, found));
        for (int i = 0; i < texts.size(); i++) {
            for (int j = i + 1; j < texts.size(); j++) {
                if (overlap(lines.get(i), lines.get(j))) {
                    found.add("重疊：" + describe(texts.get(i)) + " 和 " + describe(texts.get(j)));
                }
            }
        }
        return found;
    }

    private static Context configure(boolean night, float fontScale) {
        RuntimeEnvironment.setQualifiers("zh-rTW-w411dp-h891dp-" + (night ? "night" : "notnight") + "-xhdpi");
        RuntimeEnvironment.setFontScale(fontScale);
        return RuntimeEnvironment.getApplication();
    }

    private static View apply(RemoteViews remote, Context context, ViewGroup parent, SizeF size) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return remote.apply(context, parent);
        // 桌面會依大小挑 RemoteViews(Map<SizeF, RemoteViews>) 裡的版面，那個入口沒有公開
        try {
            for (Method m : RemoteViews.class.getMethods()) {
                Class<?>[] p = m.getParameterTypes();
                if (m.getName().equals("apply") && p.length == 4 && p[3] == SizeF.class) {
                    return (View) m.invoke(remote, context, parent, null, size);
                }
            }
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e.getCause() != null ? e.getCause() : e);
        }
        throw new AssertionError("找不到 RemoteViews.apply(Context, ViewGroup, handler, SizeF)");
    }

    private static ListAdapter adapter(Context context, RemoteViewsFactory rows) {
        rows.onCreate();
        rows.onDataSetChanged();
        return new BaseAdapter() {
            @Override public int getCount() {
                return rows.getCount();
            }

            @Override public Object getItem(int position) {
                return position;
            }

            @Override public long getItemId(int position) {
                return rows.getItemId(position);
            }

            @Override public View getView(int position, View old, ViewGroup parent) {
                return rows.getViewAt(position).apply(context, parent);
            }
        };
    }

    private static int px(int dp) {
        return Math.round(dp * DENSITY);
    }

    private static void layout(View v, int width, int height) {
        // 第二次排版前要先標記，否則大小相同的子元件不會重排
        v.forceLayout();
        v.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
        v.layout(0, 0, width, height);
    }

    private static int hiddenBelow(View v) {
        int most = 0;
        if (v instanceof ScrollView && ((ScrollView) v).getChildCount() > 0) {
            most = ((ScrollView) v).getChildAt(0).getBottom() + v.getPaddingBottom() - v.getHeight();
        } else if (v instanceof AbsListView && v.canScrollVertically(1)) {
            most = px(100);
        }
        if (v instanceof ViewGroup && v.getVisibility() == View.VISIBLE) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) most = Math.max(most, hiddenBelow(g.getChildAt(i)));
        }
        return most;
    }

    private static Shots shoot(String name, View root, boolean night) {
        Bitmap bitmap = Bitmap.createBitmap(root.getWidth(), root.getHeight(), Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        // 桌布的替身：半透明或沒畫底色的地方看得出來
        canvas.drawColor(night ? 0xFF37474F : 0xFFB0BEC5);
        root.draw(canvas);
        File file = new File(System.getProperty("tradegate.shots", "build/shots"),
                name + "-api" + Build.VERSION.SDK_INT + ".png");
        file.getParentFile().mkdirs();
        try (FileOutputStream out = new FileOutputStream(file)) {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out);
        } catch (IOException e) {
            throw new AssertionError(e);
        }
        return new Shots(file, problems(root), root);
    }

    private static void collect(View v, List<TextView> out) {
        if (v.getVisibility() != View.VISIBLE || v.getAlpha() == 0) return;
        if (v instanceof TextView) {
            out.add((TextView) v);
        } else if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) collect(g.getChildAt(i), out);
        }
    }

    /** 回傳每一行在 root 座標裡、捲動範圍內看得到的位置。 */
    private static List<Rect> check(TextView t, View root, List<String> found) {
        List<Rect> lines = new ArrayList<>();
        int width = t.getWidth() - t.getCompoundPaddingLeft() - t.getCompoundPaddingRight();
        int height = t.getHeight() - t.getCompoundPaddingTop() - t.getCompoundPaddingBottom();
        if (t.length() == 0) {
            CharSequence hint = t.getHint();
            if (hint != null && t.getMaxLines() == 1 && Layout.getDesiredWidth(hint, t.getPaint()) > width + SLACK) {
                found.add("提示文字比元件寬：" + describe(t));
            }
            return lines;
        }
        if (t.getText().toString().trim().isEmpty()) return lines;
        Layout layout = t.getLayout();
        if (layout == null) {
            found.add("沒有排版：" + describe(t));
            return lines;
        }
        if (layout.getHeight() > height + SLACK) {
            found.add("文字比元件高（" + layout.getHeight() + " > " + height + " px）：" + describe(t));
        }
        float widest = 0;
        boolean ellipsis = false;
        for (int i = 0; i < layout.getLineCount(); i++) {
            ellipsis |= layout.getEllipsisCount(i) > 0;
            widest = Math.max(widest, layout.getLineMax(i));
            int base = layout.getLineBaseline(i);
            Rect line = new Rect((int) layout.getLineLeft(i), base + layout.getLineAscent(i),
                    (int) Math.ceil(layout.getLineRight(i)), base + layout.getLineDescent(i));
            line.offset(t.getTotalPaddingLeft() - t.getScrollX(), t.getTotalPaddingTop() - t.getScrollY());
            lines.add(line);
        }
        if (ellipsis) found.add("被省略：" + describe(t));
        if (!ellipsis && widest > width + SLACK) {
            found.add("文字比元件寬（" + (int) widest + " > " + width + " px）：" + describe(t));
        }
        // 超出自己的部分上面已經報了，往上只看元件內的
        Rect own = new Rect(0, 0, t.getWidth(), t.getHeight());
        lines.removeIf(line -> !line.intersect(own));

        boolean outside = false;
        for (View v = t; v != root; v = (View) v.getParent()) {
            View parent = (View) v.getParent();
            for (Rect line : lines) line.offset(v.getLeft() - parent.getScrollX(), v.getTop() - parent.getScrollY());
            Rect box = new Rect(0, 0, parent.getWidth(), parent.getHeight());
            // 可捲動的方向，超出的部分捲得到，不算截字
            boolean vertical = parent instanceof ScrollView || parent instanceof AbsListView;
            boolean horizontal = parent instanceof HorizontalScrollView;
            for (Rect line : lines) {
                outside |= !horizontal && (line.left < -SLACK || line.right > box.right + SLACK);
                outside |= !vertical && (line.top < -SLACK || line.bottom > box.bottom + SLACK);
            }
            lines.removeIf(line -> !line.intersect(box));
        }
        if (outside) found.add("超出上層範圍：" + describe(t));
        return lines;
    }

    private static boolean overlap(List<Rect> a, List<Rect> b) {
        for (Rect x : a) {
            for (Rect y : b) {
                Rect both = new Rect();
                if (both.setIntersect(x, y) && both.width() > SLACK && both.height() > SLACK) return true;
            }
        }
        return false;
    }

    private static String describe(TextView t) {
        String id = "";
        if (t.getId() != View.NO_ID) {
            try {
                id = t.getResources().getResourceEntryName(t.getId()) + " ";
            } catch (android.content.res.Resources.NotFoundException e) {
                id = "#" + t.getId() + " ";
            }
        }
        return id + "「" + (t.length() == 0 ? t.getHint() : t.getText()) + "」";
    }
}
