package tw.tradegate;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import android.app.AlarmManager;
import android.app.Application;
import android.app.job.JobScheduler;
import android.appwidget.AppWidgetManager;
import android.content.Intent;
import android.os.Build;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ListView;
import android.widget.TextView;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;

import tw.tradegate.core.Kv;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;

/** 小工具接到系統上的部分：點擊、生命週期、儲存壞掉。 */
@RunWith(RobolectricTestRunner.class)
public class WidgetTest {
    private final Application c = RuntimeEnvironment.getApplication();
    private Scene scene;

    @Before
    public void setUp() {
        scene = Scene.normal();
        use(scene.kv);
    }

    @After
    public void tearDown() {
        App.replace(null);
    }

    private void use(Kv kv) {
        App.replace(new App(kv, scene.clock, scene.http(), null, 0));
    }

    private static Kv broken() {
        return new Kv() {
            @Override
            public String get(String key) {
                throw new UncheckedIOException(new IOException("disk"));
            }

            @Override
            public void put(String key, String value) {
                throw new UncheckedIOException(new IOException("disk full"));
            }
        };
    }

    private int add(Class<? extends BoardWidget> type) {
        return Shadows.shadowOf(AppWidgetManager.getInstance(c)).createWidget(type, R.layout.widget);
    }

    private View view(int id) {
        return Shadows.shadowOf(AppWidgetManager.getInstance(c)).getViewFor(id);
    }

    private static String all(View v) {
        if (v.getVisibility() != View.VISIBLE) return "";
        if (v instanceof TextView) return ((TextView) v).getText() + "\n";
        StringBuilder b = new StringBuilder();
        if (v instanceof ViewGroup) {
            for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) b.append(all(((ViewGroup) v).getChildAt(i)));
        }
        return b.toString();
    }

    private void waitFor(int id, String text) throws InterruptedException {
        for (int i = 0; i < 200 && !all(view(id)).contains(text); i++) Thread.sleep(25);
        assertTrue(all(view(id)), all(view(id)).contains(text));
    }

    private int jobs() {
        return c.getSystemService(JobScheduler.class).getAllPendingJobs().size();
    }

    @Test
    public void drawsAndKnowsWhetherAnyExists() throws Exception {
        assertFalse(Widgets.any(c));
        int id = add(MediumWidget.class);
        assertTrue(Widgets.any(c));
        Widgets.drawAll(c);
        waitFor(id, "20 日低點");
        assertFalse(all(view(id)).contains("讀取中"));
    }

    /** 讀寫都失敗：說得出來，按 ↻ 也不會閃退。 */
    @Test
    public void brokenStorageIsSaidOutLoud() throws Exception {
        int medium = add(MediumWidget.class), large = add(LargeWidget.class);
        use(broken());
        Widgets.drawAll(c);
        waitFor(medium, "讀不到手機上的資料");
        waitFor(large, "讀不到手機上的資料");
        assertFalse(BoardWidget.old(c));
        Updates.now(c, null);
        ListService.Rows rows = new ListService.Rows(c, 330, () -> Widgets.source(c));
        rows.onDataSetChanged();
        assertEquals(1, rows.getCount());
    }

    @Test
    public void taps() {
        scene = new Scene().coins("BTCUSDT", "幣安人生USDT").refresh();
        use(scene.kv);
        View v = Widgets.build(c, 1, scene.source(), false, 380, 300).apply(c, new FrameLayout(c));
        ViewGroup body = v.findViewById(R.id.body);
        for (int i = 0; i < 2; i++) {
            body.getChildAt(i).performClick();
            Intent open = Shadows.shadowOf(c).getNextStartedActivity();
            assertEquals(MainActivity.class.getName(), open.getComponent().getClassName());
            assertEquals(scene.symbols.get(i), open.getStringExtra(MainActivity.EXTRA_SYMBOL));
            assertEquals(scene.symbols.get(i), open.getData().getLastPathSegment());
        }
        v.performClick();
        assertFalse(Shadows.shadowOf(c).getNextStartedActivity().hasExtra(MainActivity.EXTRA_SYMBOL));
        View refresh = v.findViewById(R.id.refresh);
        assertEquals("更新", refresh.getContentDescription().toString());
        refresh.performClick();
        List<Intent> sent = Shadows.shadowOf(c).getBroadcastIntents();
        assertEquals(Updates.ACTION_REFRESH, sent.get(sent.size() - 1).getAction());
        assertEquals(EventReceiver.class.getName(), sent.get(sent.size() - 1).getComponent().getClassName());
    }

    @Test
    public void largeListScrollsAndEachRowOpensItsCoin() {
        assumeTrue("以下的版本靠桌面連 ListService，JVM 裡沒有", Build.VERSION.SDK_INT >= 31);
        Shots s = Shots.widget("large-scroll", 330, 380, false, 1,
                x -> Widgets.build(x, 1, scene.source(), true, 330, 380));
        ListView list = s.root.findViewById(R.id.list);
        assertEquals(8, list.getCount());
        assertTrue(list.canScrollVertically(1));
        list.performItemClick(list.getChildAt(1), 1, 1);
        Intent open = Shadows.shadowOf(c).getNextStartedActivity();
        assertEquals("SOLUSDT", open.getStringExtra(MainActivity.EXTRA_SYMBOL));
    }

    @Test
    public void oldMeansAScheduledTimePassedOrLastRunFailed() {
        assertFalse(BoardWidget.old(c));
        scene.later(3 * 3_600_000L);
        assertFalse(BoardWidget.old(c));
        scene.later(3_600_000L); // 12:02，過了 12:01
        assertTrue(BoardWidget.old(c));
        scene.refresh();
        assertFalse(BoardWidget.old(c));
        scene.offline().later(60_000).refresh();
        assertTrue(BoardWidget.old(c));
        use(new Scene().kv);
        assertTrue(BoardWidget.old(c));
    }

    @Test
    public void updateSchedulesAndDraws() throws Exception {
        int id = add(MediumWidget.class); // 會呼叫 onUpdate
        waitFor(id, "20 日低點");
        assertNotEquals(0, jobs());
        assertNotNull(Shadows.shadowOf(c.getSystemService(AlarmManager.class)).peekNextScheduledAlarm());
        new LargeWidget().onDisabled(c); // 還有別的小工具就不停
        assertNotEquals(0, jobs());
    }

    @Test
    public void lastOneRemovedStopsEverything() {
        Updates.ensureScheduled(c);
        assertNotEquals(0, jobs());
        new MediumWidget().onDisabled(c);
        assertEquals(0, jobs());
        assertEquals(0, Shadows.shadowOf(c.getSystemService(AlarmManager.class)).getScheduledAlarms().size());
    }
}
