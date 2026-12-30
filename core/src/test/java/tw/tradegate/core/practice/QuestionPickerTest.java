package tw.tradegate.core.practice;

import static org.junit.Assert.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import org.junit.Test;

import tw.tradegate.core.Fakes.MemoryKv;
import tw.tradegate.rules.Bar;

public class QuestionPickerTest {
    private static QuestionPicker picker(long seed) {
        return new QuestionPicker(P.phone(), new Random(seed), new MemoryKv());
    }

    private static Reveal reveal(Session s) {
        while (!s.finished()) s.step();
        return s.reveal();
    }

    /** 每兩題剛好一題訊號、一題非訊號，而且同一類幣；兩個方向和山寨幣做空日都會出現。 */
    @Test
    public void everyPairIsBalanced() {
        int longs = 0, shorts = 0, altShort = 0, signalFirst = 0;
        for (long seed = 0; seed < 5; seed++) {
            QuestionPicker p = picker(seed);
            for (int i = 0; i < 100; i++) {
                Session a = p.next(), b = p.next();
                Verdict x = a.answer(Choice.NONE), y = b.answer(Choice.NONE);
                assertTrue(x.signalQuestion != y.signalQuestion);
                assertEquals(a.question().category, b.question().category);
                if (x.signalQuestion) signalFirst++;
                for (Verdict v : new Verdict[] {x, y}) {
                    if (v.rule == Choice.LONG) longs++;
                    if (v.rule == Choice.SHORT) shorts++;
                    for (Reason r : v.reasons) if (r.code == Reason.Code.ALT_NOT_SHORTED) altShort++;
                }
            }
        }
        assertEquals(500, longs + shorts);
        assertTrue("shorts " + shorts, shorts > 30);
        assertTrue("alt short days " + altShort, altShort > 5);
        assertTrue("signal first " + signalFirst, signalFirst > 200 && signalFirst < 300);
    }

    @Test
    public void leavesEnoughBarsOnBothSides() {
        Map<String, List<Bar>> data = P.phone();
        QuestionPicker p = picker(3);
        for (int i = 0; i < 300; i++) {
            Session s = p.next();
            s.answer(Choice.NONE);
            Reveal r = reveal(s);
            List<Bar> bars = data.get(r.symbol);
            assertTrue(r.decisionTime >= bars.get(200).openTime);
            assertTrue(r.decisionTime <= bars.get(bars.size() - 31).openTime);
        }
    }

    @Test
    public void sameSeedSameQuestions() {
        Map<String, List<Bar>> shuffled = new LinkedHashMap<>();
        List<String> keys = new ArrayList<>(P.phone().keySet());
        java.util.Collections.reverse(keys);
        for (String k : keys) shuffled.put(k, P.phone().get(k));
        QuestionPicker a = picker(42), b = new QuestionPicker(shuffled, new Random(42), new MemoryKv());
        QuestionPicker c = picker(43);
        boolean differs = false;
        for (int i = 0; i < 40; i++) {
            String x = P.dump(a.next().question());
            assertEquals(x, P.dump(b.next().question()));
            differs |= !x.equals(P.dump(c.next().question()));
        }
        assertTrue(differs);
    }

    /** 選哪一題不看之後的走勢：把最後 30 根換掉，出的題完全一樣。 */
    @Test
    public void choiceDoesNotDependOnTheFuture() {
        Map<String, List<Bar>> junk = new HashMap<>();
        P.phone().forEach((k, v) -> junk.put(k, P.garbageAfter(v, v.size() - 31)));
        // 亂數價格要合法，不然整個幣會被略過，這個測試就沒意義
        QuestionPicker a = picker(9), b = new QuestionPicker(junk, new Random(9), new MemoryKv());
        for (int i = 0; i < 200; i++) assertEquals(P.dump(a.next().question()), P.dump(b.next().question()));
    }

    @Test
    public void recentQuestionsAreNotRepeated() {
        QuestionPicker p = picker(5);
        List<Reveal> seen = new ArrayList<>();
        for (int i = 0; i < 300; i++) {
            Session s = p.next();
            s.answer(Choice.NONE);
            Reveal r = reveal(s);
            for (int j = Math.max(0, i - QuestionPicker.RECENT); j < i; j++) {
                Reveal o = seen.get(j);
                assertFalse(o.symbol.equals(r.symbol)
                        && Math.abs(o.decisionTime - r.decisionTime) < QuestionPicker.MIN_APART_DAYS * P.DAY);
            }
            seen.add(r);
        }
    }

    /** 每一題都重建 picker（畫面被系統收掉），各半和不重複仍然成立。 */
    @Test
    public void survivesRecreation() {
        MemoryKv kv = new MemoryKv();
        Random random = new Random(1);
        for (int i = 0; i < 20; i++) {
            boolean a = new QuestionPicker(P.phone(), random, kv).next().answer(Choice.NONE).signalQuestion;
            boolean b = new QuestionPicker(P.phone(), random, kv).next().answer(Choice.NONE).signalQuestion;
            assertTrue(a != b);
        }
        for (String bad : new String[] {"", "{", "[]", "{\"recent\":[{}]}", "{\"recent\":[],\"owed\":3,\"group\":0}"}) {
            kv.put(QuestionPicker.KEY, bad);
            assertNotNull(new QuestionPicker(P.phone(), random, kv).next());
        }
        kv.put(QuestionPicker.KEY, "{\"recent\":[],\"owed\":true,\"group\":99}");
        assertTrue(new QuestionPicker(P.phone(), random, kv).next().answer(Choice.NONE).signalQuestion);
    }

    /** 只有一兩個訊號日時還是出得了題，也維持各半。 */
    @Test
    public void tinyPoolStillWorks() {
        double[] tail = new double[40];
        java.util.Arrays.fill(tail, 105);
        tail[0] = 110;
        QuestionPicker p = new QuestionPicker(Map.of("ADAUSDT", P.scene(tail)), new Random(1), new MemoryKv());
        assertTrue(p.available());
        for (int i = 0; i < 20; i++) {
            assertTrue(p.next().answer(Choice.NONE).signalQuestion != p.next().answer(Choice.NONE).signalQuestion);
        }
    }

    @Test
    public void saysWhenThereIsNotEnoughData() {
        // 太短、完全沒有訊號、有缺口，都不出題
        List<Bar> gap = new ArrayList<>(P.phone().get("BTCUSDT"));
        gap.remove(500);
        Map<String, List<Bar>> m = new HashMap<>();
        m.put("BTCUSDT", gap);
        m.put("ETHUSDT", P.scene(new double[] {100}).subList(0, 150));
        m.put("ADAUSDT", new ArrayList<>());
        double[] flat = new double[400];
        java.util.Arrays.fill(flat, 100);
        m.put("SOLUSDT", P.daily(flat));
        QuestionPicker p = new QuestionPicker(m, new Random(1), new MemoryKv());
        assertFalse(p.available());
        assertThrows(IllegalStateException.class, p::next);
    }

    /** 呼叫的人之後改了清單，已經出的題不受影響。 */
    @Test
    public void copiesItsInput() {
        Map<String, List<Bar>> m = new HashMap<>();
        P.phone().forEach((k, v) -> m.put(k, new ArrayList<>(v)));
        QuestionPicker a = new QuestionPicker(m, new Random(2), new MemoryKv()), b = picker(2);
        m.values().forEach(List::clear);
        assertEquals(P.dump(b.next().question()), P.dump(a.next().question()));
    }
}
