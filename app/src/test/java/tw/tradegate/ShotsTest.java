package tw.tradegate;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.RemoteViews;
import android.widget.RemoteViewsService;
import android.widget.ScrollView;
import android.widget.TextView;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;

import java.util.List;
import java.util.function.Function;

/** 截圖工具本身的測試。樣本用框架內建的版面或程式碼組出來，不必在 app 裡放假版面。 */
@RunWith(RobolectricTestRunner.class)
public class ShotsTest {
    private static final String LINE = "BTC 可開空：跌破 20 日低點，骨直說黃";

    private static Function<Context, RemoteViews> row(String text) {
        return context -> {
            RemoteViews v = new RemoteViews(context.getPackageName(), android.R.layout.simple_list_item_1);
            v.setTextViewText(android.R.id.text1, text);
            boolean night = (context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                    == Configuration.UI_MODE_NIGHT_YES;
            v.setInt(android.R.id.text1, "setBackgroundColor", night ? 0xFF101418 : Color.WHITE);
            v.setTextColor(android.R.id.text1, night ? Color.WHITE : Color.BLACK);
            return v;
        };
    }

    @Test public void widgetInEveryLook() {
        int height = 0;
        for (float scale : new float[]{1f, 1.3f, 2f}) {
            for (boolean night : new boolean[]{false, true}) {
                Shots s = Shots.widget("sample-" + (night ? "night" : "day") + "-" + scale, 320, 160, night, scale,
                        row(LINE));
                assertEquals(List.of(), s.problems);
                Bitmap b = BitmapFactory.decodeFile(s.png.getPath());
                assertEquals(640, b.getWidth());
                assertEquals(320, b.getHeight());
                assertEquals(night ? 0xFF101418 : Color.WHITE, b.getPixel(2, 2));
            }
            TextView t = Shots.widget("sample-size", 320, 160, false, scale, row(LINE)).root
                    .findViewById(android.R.id.text1);
            assertTrue("字體放大要真的變大", t.getLineHeight() > height);
            height = t.getLineHeight();
        }
    }

    @Test public void clippedWidgetIsCaught() {
        Shots s = Shots.widget("sample-clipped", 90, 48, false, 1.3f, row(LINE));
        assertEquals(s.problems.toString(), 1, s.problems.size());
        assertTrue(s.problems.get(0), s.problems.get(0).startsWith("文字比元件高"));
    }

    @Test public void chineseIsNotBoxes() {
        Paint p = new Paint();
        p.setTextSize(40);
        for (String c : new String[]{"開", "單", "守", "門", "↻", "・"}) assertTrue(c, p.hasGlyph(c));
        assertNotEquals(ink(p, "開"), ink(p, "單"));
    }

    private static int ink(Paint p, String s) {
        Bitmap b = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888);
        new Canvas(b).drawText(s, 2, 40, p);
        int[] px = new int[48 * 48];
        b.getPixels(px, 0, 48, 0, 0, 48, 48);
        return java.util.Arrays.hashCode(px);
    }

    @Test public void checkerNamesEachKind() {
        assertProblems(f -> text(f, "短", 0, 0, 200, 60));
        assertProblems(f -> {
            TextView t = text(f, LINE, 0, 0, 100, 60);
            t.setSingleLine();
            t.setEllipsize(TextUtils.TruncateAt.END);
        }, "被省略");
        assertProblems(f -> text(f, LINE, 0, 0, 100, 60).setSingleLine(), "文字比元件寬");
        assertProblems(f -> text(f, LINE, 0, 0, 100, 60).setMaxLines(1), "文字比元件高");
        assertProblems(f -> text(f, "短", 0, 0, 200, 10), "文字比元件高");
        assertProblems(f -> text(f, "開單守門", 380, 0, 200, 60), "超出上層範圍");
        assertProblems(f -> {
            text(f, "開單守門", 0, 0, 200, 60);
            text(f, "可開", 20, 10, 200, 60);
        }, "重疊");
        assertProblems(f -> {
            text(f, "開單守門", 0, 0, 200, 60);
            text(f, "可開", 20, 10, 200, 60).setVisibility(View.GONE);
        });
    }

    @Test public void scrolledListRowsAreNotClipped() {
        assertProblems(f -> {
            ScrollView scroll = new ScrollView(f.getContext());
            FrameLayout tall = new FrameLayout(f.getContext());
            text(tall, "看得到", 0, 0, 200, 60);
            text(tall, "只露出上半", 0, 85, 200, 60);
            text(tall, "要捲才看得到", 0, 200, 200, 60);
            scroll.addView(tall);
            f.addView(scroll, new FrameLayout.LayoutParams(400, 100));
        });
    }

    @Test public void widgetListRowsComeFromTheFactory() {
        Shots s = Shots.widget("sample-list", 320, 120, false, 1f,
                c -> new RemoteViews(c.getPackageName(), android.R.layout.list_content), android.R.id.list, new Rows());
        assertEquals(List.of(), s.problems);
        ListView list = s.root.findViewById(android.R.id.list);
        assertEquals(20, list.getCount());
        assertEquals("第 1 列", ((TextView) list.getChildAt(0).findViewById(android.R.id.text1)).getText().toString());
    }

    private static final class Rows implements RemoteViewsService.RemoteViewsFactory {
        @Override public void onCreate() {
        }

        @Override public void onDataSetChanged() {
        }

        @Override public void onDestroy() {
        }

        @Override public int getCount() {
            return 20;
        }

        @Override public RemoteViews getViewAt(int i) {
            return row("第 " + (i + 1) + " 列").apply(RuntimeEnvironment.getApplication());
        }

        @Override public RemoteViews getLoadingView() {
            return null;
        }

        @Override public int getViewTypeCount() {
            return 1;
        }

        @Override public long getItemId(int i) {
            return i;
        }

        @Override public boolean hasStableIds() {
            return true;
        }
    }

    private interface Fill {
        void into(FrameLayout f);
    }

    private static void assertProblems(Fill fill, String... kinds) {
        FrameLayout f = new FrameLayout(RuntimeEnvironment.getApplication());
        fill.into(f);
        f.measure(View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(200, View.MeasureSpec.EXACTLY));
        f.layout(0, 0, 400, 200);
        List<String> found = Shots.problems(f);
        assertEquals(found.toString(), kinds.length, found.size());
        for (int i = 0; i < kinds.length; i++) assertTrue(found.get(i), found.get(i).startsWith(kinds[i]));
    }

    private static TextView text(FrameLayout f, String s, int x, int y, int w, int h) {
        TextView t = new TextView(f.getContext());
        t.setText(s);
        t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, 24);
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(w, h);
        p.leftMargin = x;
        p.topMargin = y;
        f.addView(t, p);
        return t;
    }

    @Test public void activityIsShotToTheEnd() {
        Shadows.shadowOf(RuntimeEnvironment.getApplication().getPackageManager())
                .addActivityIfNotPresent(new ComponentName(RuntimeEnvironment.getApplication(), Tall.class));
        TextView[] last = new TextView[1];
        Shots s = Shots.activity("sample-activity", Tall.class, new Intent(), 360, 640, true, 1.3f, a -> {
            last[0] = a.last;
            a.last.setText("最後一行");
        });
        assertEquals(List.of(), s.problems);
        assertEquals(720, s.root.getWidth());
        assertTrue(s.root.getHeight() > 1280);
        Rect at = new Rect(0, 0, last[0].getWidth(), last[0].getHeight());
        ((ViewGroup) s.root).offsetDescendantRectToMyCoords(last[0], at);
        assertTrue("最後一行要在圖裡", at.top > 1280 && at.bottom <= s.root.getHeight());
    }

    public static final class Tall extends Activity {
        TextView last;

        @Override protected void onCreate(Bundle state) {
            super.onCreate(state);
            LinearLayout column = new LinearLayout(this);
            column.setOrientation(LinearLayout.VERTICAL);
            for (int i = 1; i <= 40; i++) {
                last = new TextView(this);
                last.setText("第 " + i + " 行，" + LINE);
                last.setTextSize(16);
                column.addView(last);
            }
            ScrollView scroll = new ScrollView(this);
            scroll.addView(column, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            setContentView(scroll);
        }
    }
}
