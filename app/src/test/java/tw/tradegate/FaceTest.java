package tw.tradegate;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import tw.tradegate.core.board.Board;
import tw.tradegate.core.board.Busy;
import tw.tradegate.rules.Direction;
import tw.tradegate.rules.Strategy;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/** 放幾個幣、先放誰、寫什麼。字寬用固定的假數字，不受字型影響。 */
@RunWith(RobolectricTestRunner.class)
public class FaceTest {
    /** 中文一個字寬、其他半個字寬，行高 1.2 倍。 */
    static Face.Measure font(float scale) {
        return new Face.Measure() {
            @Override
            public float dp(float sp) {
                return sp * scale;
            }

            @Override
            public float width(String s, float size, boolean bold) {
                float w = 0;
                for (char c : s.toCharArray()) w += c > 0x2000 ? size : size / 2;
                return w;
            }

            @Override
            public float height(String s, float size, boolean bold, float room) {
                return (float) Math.ceil(width(s, size, bold) / room) * size * 1.2f;
            }
        };
    }

    private static final Face.Measure ONE = font(1);

    private static List<String> text(List<Face.Line> lines) {
        return lines.stream().map(l -> l.pieces.stream().map(Face.Piece::text).collect(Collectors.joining(" ")))
                .collect(Collectors.toList());
    }

    private static List<String> coins(Face.Layout l) {
        return l.rows.stream().map(Board.Row::symbol).collect(Collectors.toList());
    }

    private static Board.Row row(Scene s, String symbol) {
        return s.board().rows.stream().filter(r -> r.symbol().equals(symbol)).findFirst().orElseThrow();
    }

    private static String line(List<Face.Piece> p) {
        return p.stream().map(Face.Piece::text).collect(Collectors.joining(" "));
    }

    @Test
    public void mediumListsWhatFitsAndCountsTheRest() {
        Face.Source s = Scene.normal().source();
        Face.Layout l = Face.medium(s, 330, 190, ONE);
        assertEquals(List.of("BTCUSDT", "SOLUSDT", "XRPUSDT"), coins(l).subList(0, 3));
        assertEquals(List.of("還有 " + (8 - l.rows.size()) + " 個，點開看"), text(l.more));
        assertEquals(List.of("開單守門 08:02 更新", "12/30・可開 3・持倉 0・不開 5"), text(l.head));
        assertEquals(List.of("持倉風險 0%／2%・下個數據 1/8 非農"), text(l.foot));
        String btc = text(l.rowLines.get(0)).get(0);
        assertTrue(btc, btc.startsWith("BTC 可開空 跌破") && btc.endsWith("20 日低點"));
        // 夠高就全部列出，不用說還有幾個
        Face.Layout tall = Face.medium(s, 330, 600, ONE);
        assertEquals(8, tall.rows.size());
        assertTrue(tall.more.isEmpty());
    }

    @Test
    public void neverTallerThanTheWidgetAndNeverWithoutACoin() {
        for (Scene scene : List.of(Scene.normal(), Scene.held(), Scene.stale(), Scene.failed())) {
            Face.Source s = scene.source();
            for (float font : new float[] {0.85f, 1, 1.3f, 2}) {
                for (float w = 250; w <= 600; w += 50) {
                    for (float h = 110; h <= 400; h += 29) {
                        Face.Layout l = Face.medium(s, w, h, font(font));
                        String at = w + "x" + h + "@" + font;
                        assertTrue(at + " " + l.total(), l.total() <= h + 0.01f);
                        assertFalse(at, l.rows.isEmpty());
                        assertEquals(at, l.rows.size() < s.board.rows.size(), !l.more.isEmpty());
                        assertTrue(at + " " + l.k, l.k * font >= 0.74f);
                    }
                }
            }
        }
    }

    @Test
    public void actionsComeFirstAndAreCountedWhenHidden() {
        Face.Source s = Scene.held().source();
        Face.Layout big = Face.medium(s, 400, 400, ONE);
        // 不用動的持倉（ETH）排在要動手的後面
        assertEquals(List.of("BTCUSDT", "SOLUSDT", "DOGEUSDT", "ETHUSDT"), coins(big).subList(0, 4));
        assertEquals("SOL 今天把止損移到 100.56", text(big.rowLines.get(1)).get(0));
        // 矮的時候縮短句子，讓三個要動手的都看得到
        Face.Layout mid = Face.medium(s, 330, 160, ONE);
        assertEquals(List.of("BTCUSDT", "SOLUSDT", "DOGEUSDT"), coins(mid));
        assertEquals("BTC 碰過止損，請確認 另 1 筆", text(mid.rowLines.get(0)).get(0));
        Face.Layout small = Face.medium(s, 250, 110, ONE);
        assertEquals(List.of("BTCUSDT"), coins(small));
        assertEquals("還有 6 個，其中 2 個要處理，點開看", String.join("", text(small.more)));
    }

    /** 同一個幣兩筆：先說比較急的，兩筆在大尺寸都看得到。 */
    @Test
    public void severalHoldingsOnOneCoin() {
        Board.Row btc = row(Scene.held(), "BTCUSDT");
        assertEquals("BTC 短期：價格碰過止損 97.1，請確認是否已出場 另 1 筆持倉", line(Face.brief(btc)));
        Tile t = Tile.of(btc, true);
        assertEquals("要處理", t.pill());
        assertEquals(new Tile.Text("短期：價格碰過止損 97.1，請確認是否已出場", true), t.lines().get(0));
        assertEquals(new Tile.Text("中期：今天把止損移到 99.459", true), t.lines().get(1));
        assertTrue(t.lines().get(2).words(), t.lines().get(2).words().contains("・長期目標 "));
    }

    @Test
    public void longTermTargetZeroSaysSell() {
        Scene s = new Scene().down("BTCUSDT").hold("BTCUSDT", Strategy.LONG_TERM, Direction.LONG, Double.NaN).refresh();
        assertEquals("BTC 長期目標 0%，要賣出", line(Face.brief(row(s, "BTCUSDT"))));
        assertEquals("ETH 長期持有", line(Face.brief(row(Scene.held(), "ETHUSDT"))));
    }

    /** 自己長抱的不用賣，但不能蓋掉同一個幣另一筆要賣的。 */
    @Test
    public void ownHoldingDoesNotHideWhatMustBeSold() {
        Scene s = new Scene().down("BTCUSDT").keep("BTCUSDT").refresh();
        assertEquals("BTC 自己長抱，不照規則賣", line(Face.brief(row(s, "BTCUSDT"))));
        assertFalse(row(s, "BTCUSDT").needsAction());
        s.hold("BTCUSDT", Strategy.LONG_TERM, Direction.LONG, Double.NaN);
        assertTrue(line(Face.brief(row(s, "BTCUSDT"))), line(Face.brief(row(s, "BTCUSDT"))).startsWith("BTC 長期：長期目標 0%，照規則的要賣出"));
        assertTrue(line(Face.tight(row(s, "BTCUSDT"), false)).contains("照規則的要賣出"));
        assertEquals(2, Face.stopLines(row(s, "BTCUSDT").stops, row(s, "BTCUSDT"), true).size());
    }

    @Test
    public void largeShowsShortAndLongOnlyForMajors() {
        Scene s = Scene.normal();
        assertTrue(Tile.of(row(s, "BTCUSDT"), true).lines().get(1).words().startsWith("短期"));
        assertTrue(Tile.of(row(s, "ETHUSDT"), true).lines().get(1).words().startsWith("短期"));
        assertEquals(1, Tile.of(row(s, "SOLUSDT"), true).lines().size());
        assertNotNull(Tile.of(row(s, "SOLUSDT"), true).price());
        assertNull("舊資料不放價格", Tile.of(row(s, "SOLUSDT"), false).price());
        assertEquals(8, Face.list(s.source()).size());
    }

    @Test
    public void untestedCoinIsMarked() {
        Board.Row pepe = row(new Scene().coins("PEPEUSDT").up("PEPEUSDT").refresh(), "PEPEUSDT");
        assertTrue(line(Face.brief(pepe)), line(Face.brief(pepe)).startsWith("PEPE 可開多 未回測 突破"));
        assertTrue(Tile.of(pepe, true).lines().contains(new Tile.Text("未回測", true)));
        assertTrue(line(Face.tight(pepe, false)).contains("未回測"));
    }

    /** 走勢：剛好 30 天的漲跌；不足 30 天或中間缺一天就不畫。 */
    @Test
    public void trendNeedsThirtyUnbrokenDays() {
        List<tw.tradegate.core.data.Candle> daily = row(Scene.normal(), "SOLUSDT").coin.daily.value;
        int n = daily.size();
        double first = daily.get(n - 31).bar.close, last = daily.get(n - 1).bar.close;
        assertEquals(last / first - 1, Trend.of(daily).change(), 1e-12);
        assertNotNull(Trend.of(daily.subList(n - 31, n)));
        assertNull(Trend.of(daily.subList(n - 30, n)));
        List<tw.tradegate.core.data.Candle> gap = new ArrayList<>(daily);
        gap.remove(n - 5);
        assertNull(Trend.of(gap));
        assertNull(Trend.of(null));
        assertEquals("+5.2%", new Trend(new double[] {100, 105.2}).words());
        assertEquals("−3.1%", new Trend(new double[] {100, 96.9}).words());
        assertEquals("0.0%", new Trend(new double[] {100, 99.99}).words());
    }

    /** 止損的話要寫得下：好幾筆要處理時不畫走勢，舊資料的持倉也不畫。 */
    @Test
    public void trendGivesWayToStops() {
        assertNull(Tile.of(row(Scene.held(), "BTCUSDT"), true).trend());
        assertNotNull(Tile.of(row(Scene.held(), "SOLUSDT"), true).trend());
        assertNull(Tile.of(row(Scene.held(), "SOLUSDT"), false).trend());
        assertEquals(Tile.Kind.SHORT, Tile.of(row(Scene.normal(), "BTCUSDT"), true).kind());
        assertEquals(Tile.Kind.LONG, Tile.of(row(Scene.normal(), "SOLUSDT"), true).kind());
    }

    /** 可開多是綠、可開空是紅，顏色一定跟著寫明方向的字。 */
    @Test
    public void colours() {
        List<Face.Seg> all = new ArrayList<>();
        for (Scene s : List.of(Scene.normal(), Scene.held(), Scene.stale())) {
            for (Board.Row r : s.board().rows) for (Face.Piece p : Face.brief(r)) all.addAll(p.segs);
        }
        int up = 0, down = 0;
        for (Face.Seg s : all) {
            if (s.tone == Face.Tone.UP) up++;
            if (s.tone == Face.Tone.DOWN) down++;
            if (s.tone == Face.Tone.UP) assertTrue(s.text, s.text.endsWith("多"));
            if (s.tone == Face.Tone.DOWN) assertTrue(s.text, s.text.endsWith("空"));
            if (s.text.contains("可開")) assertTrue(s.tone == Face.Tone.UP || s.tone == Face.Tone.DOWN);
        }
        assertTrue(up > 0 && down > 0);
    }

    /** 隔天還沒更新：沒有「可開」，也沒有昨天算的止損。 */
    @Test
    public void yesterdaysSignalsAreNotShown() {
        for (Scene scene : List.of(Scene.normal().later(Scene.DAY), Scene.held().later(Scene.DAY), Scene.failed())) {
            Face.Source s = scene.source();
            Face.Layout l = Face.medium(s, 380, 600, ONE);
            StringBuilder b = new StringBuilder();
            for (List<Face.Line> r : l.rowLines) b.append(text(r));
            for (Board.Row r : s.board.rows) b.append(Tile.of(r, false));
            assertFalse(b.toString(), b.toString().contains("可開") || b.toString().contains("移到"));
            assertTrue(text(l.head).toString(), text(l.head).toString().contains("12/30 08:02"));
            assertEquals(Face.Tone.OLD, l.foot.get(0).pieces.get(0).segs.get(0).tone);
        }
    }

    @Test
    public void everyStateHasWords() {
        assertEquals("還沒有資料，點 ↻ 重試", Scene.empty().source().message());
        assertEquals("連不上幣安。還沒有資料，點 ↻ 重試", Scene.emptyFailed().source().message());
        assertEquals("第一次讀取，請等一下", Scene.empty().source(Busy.State.BUSY).message());
        assertEquals("觀察清單是空的，點開 App 新增幣種", new Scene().coins().source().message());
        assertNull(Scene.failed().source().message());
        Face.Layout broken = Face.medium(Face.Source.broken(Scene.TAIPEI, Scene.NOW), 330, 160, ONE);
        assertEquals(List.of("開單守門 08:02 讀取失敗"), text(broken.head));
        assertFalse(broken.message.isEmpty());
        // 有持倉時就算沒資料也要列出來
        assertNull(Scene.empty().hold("SOLUSDT", Strategy.MID, Direction.LONG, 90).source().message());
    }

    @Test
    public void wrapsAtDotsNotInsideAPart() {
        assertEquals(List.of("可開 1・持倉 2", "不開 5"),
                text(Face.dots("可開 1・持倉 2・不開 5", Face.Tone.INK, 10, 75, 1, ONE)));
    }

    @Test
    public void largeKeepsHalfForTheList() {
        for (float font : new float[] {1, 1.3f, 2}) {
            assertTrue(Face.large(Scene.failed().source(), 330, 380, font(font)).total() <= 190);
        }
        assertFalse(Face.large(Scene.normal().source(), 330, 380, ONE).foot.isEmpty());
    }
}
