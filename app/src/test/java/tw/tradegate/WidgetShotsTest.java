package tw.tradegate;

import static org.junit.Assert.assertEquals;

import android.os.Build;
import android.widget.ListView;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;

import tw.tradegate.core.board.Busy;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 每種狀態、深淺色、字體大小和寬度都畫一遍，不能截字。圖在 app/build/shots/。 */
@RunWith(RobolectricTestRunner.class)
public class WidgetShotsTest {
    private static final int[][] MEDIUM = {{250, 110}, {250, 180}, {330, 160}, {380, 210}, {560, 120}};
    private static final int[][] LARGE = {{250, 250}, {330, 380}, {560, 250}};

    private static Map<String, Face.Source> states() {
        Map<String, Face.Source> m = new LinkedHashMap<>();
        m.put("normal", Scene.normal().source());
        m.put("held", Scene.held().source());
        m.put("stale", Scene.stale().source());
        m.put("failed", Scene.failed().source());
        m.put("timeout", Scene.stale().source(Busy.State.TIMED_OUT));
        m.put("updating", Scene.normal().source(Busy.State.BUSY));
        m.put("empty", Scene.empty().source());
        m.put("emptyfailed", Scene.emptyFailed().source());
        m.put("nocoins", new Scene().coins().source());
        m.put("broken", Face.Source.broken(Scene.TAIPEI, Scene.NOW));
        m.put("names", new Scene().coins("1000CHEEMSUSDT", "幣安人生USDT", "1MBABYDOGEUSDT", "BTCUSDT")
                .up("1000CHEEMSUSDT", "BTCUSDT").refresh().source());
        return m;
    }

    private void all(boolean large) {
        List<String> bad = new ArrayList<>();
        for (Map.Entry<String, Face.Source> s : states().entrySet()) {
            for (int[] size : large ? LARGE : MEDIUM) {
                for (float font : new float[] {1, 1.3f, 2}) {
                    for (boolean night : new boolean[] {false, true}) {
                        String name = (large ? "large-" : "medium-") + s.getKey() + "-" + size[0] + "x" + size[1] + "-"
                                + font + (night ? "-dark" : "-light");
                        Shots shot = Shots.widget(name, size[0], size[1], night, font,
                                c -> Widgets.build(c, 1, s.getValue(), large, size[0], size[1]), R.id.list,
                                large && Build.VERSION.SDK_INT < 31 ? rows(s.getValue(), size[0]) : null);
                        for (String p : shot.problems) bad.add(name + " " + p);
                        for (android.widget.TextView t : PagesTest.texts(shot.root)) {
                            float dp = t.getTextSize() / t.getResources().getDisplayMetrics().density;
                            if (dp < 10.99f) bad.add(name + " 字太小（" + dp + "）：" + t.getText());
                        }
                    }
                }
            }
        }
        assertEquals(String.join("\n", bad), 0, bad.size());
    }

    @Test
    public void mediumIsNeverClipped() {
        all(false);
    }

    @Test
    public void largeIsNeverClipped() {
        all(true);
    }

    /** Android 11 以下走 RemoteViewsService；這裡只驗它給的每一行，桌面怎麼連服務要用真機驗。 */
    @Test
    public void oldAndroidListRows() {
        Face.Source s = Scene.normal().source();
        Shots shot = Shots.widget("large-service", 330, 380, true, 1.3f, c -> Widgets.build(c, 1, s, true, 330, 380),
                R.id.list, rows(s, 330));
        assertEquals(List.of(), shot.problems);
        assertEquals(8, ((ListView) shot.root.findViewById(R.id.list)).getCount());
    }

    private static ListService.Rows rows(Face.Source s, int width) {
        return new ListService.Rows(RuntimeEnvironment.getApplication(), width, () -> s);
    }

    /** 選小工具時的預覽和第一次畫之前的畫面。 */
    @Test
    public void previewsAndLoading() {
        for (boolean night : new boolean[] {false, true}) {
            String n = night ? "-dark" : "-light";
            assertEquals(List.of(), Shots.widget("preview-medium" + n, 280, 150, night, 1,
                    c -> new android.widget.RemoteViews(c.getPackageName(), R.layout.preview_medium)).problems);
            assertEquals(List.of(), Shots.widget("preview-large" + n, 280, 280, night, 1,
                    c -> new android.widget.RemoteViews(c.getPackageName(), R.layout.preview_large)).problems);
            assertEquals(List.of(), Shots.widget("loading" + n, 280, 150, night, 1,
                    c -> new android.widget.RemoteViews(c.getPackageName(), R.layout.widget)).problems);
        }
    }
}
