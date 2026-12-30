package tw.tradegate.core.practice;

import static org.junit.Assert.*;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import org.junit.Test;

import tw.tradegate.rules.Bar;
import tw.tradegate.rules.RuleConfig;

/** 題目和播放都不能洩漏之後的走勢、幣名、日期或真實價格。 */
public class LeakTest {
    /** 目前從公開 API 看得到的全部東西。 */
    private static String visible(Session s) {
        return P.dump(s.question()) + s.question() + P.dump(s.verdict()) + P.dump(s.steps()) + s.day() + s;
    }

    /** 出題日之後全部刪掉或換成亂數，題目、答案、理由和止損都不變。 */
    @Test
    public void dayZeroIgnoresTheFuture() {
        for (String symbol : RuleConfig.TESTED) {
            List<Bar> bars = P.fixture(symbol);
            for (int t = 200; t < bars.size() - 30; t += 41) {
                for (Choice c : Choice.values()) {
                    Session a = new Session(symbol, bars, t);
                    Session cut = new Session(symbol, new ArrayList<>(bars.subList(0, t + 1)), t);
                    Session junk = new Session(symbol, P.garbageAfter(bars, t), t);
                    String before = visible(a);
                    assertEquals(before, visible(cut));
                    assertEquals(before, visible(junk));
                    assertFalse(a.finished() || cut.finished() || junk.finished());
                    String after = P.dump(a.answer(c));
                    assertEquals(after, P.dump(cut.answer(c)));
                    assertEquals(after, P.dump(junk.answer(c)));
                    assertEquals(visible(a), visible(junk));
                }
            }
        }
    }

    /** 播到第 k 天時，第 k 天之後的資料改掉或刪掉都看不出來。 */
    @Test
    public void stepKIgnoresLaterBars() {
        int checked = 0;
        for (String symbol : RuleConfig.TESTED) {
            List<Bar> bars = P.fixture(symbol);
            for (int t = 200; t < bars.size() - 30; t += 61) {
                Session a = open(symbol, bars, t);
                if (a.verdict().playing == Choice.NONE) continue;
                for (int k = 1; !a.finished(); k++) {
                    a.step();
                    Session cut = open(symbol, new ArrayList<>(bars.subList(0, t + k + 1)), t);
                    Session junk = open(symbol, P.garbageAfter(bars, t + k), t);
                    for (int i = 0; i < k; i++) {
                        cut.step();
                        junk.step();
                    }
                    assertEquals(visible(a), visible(cut));
                    assertEquals(visible(a), visible(junk));
                    checked++;
                }
            }
        }
        assertTrue(checked > 1000);
    }

    private static Session open(String symbol, List<Bar> bars, int t) {
        Session s = new Session(symbol, bars, t);
        if (s.answer(Choice.LONG).play == Verdict.Play.OK) return s;
        s = new Session(symbol, bars, t);
        s.answer(Choice.SHORT);
        return s;
    }

    /** 整段價格乘上任何倍數、換日期、換同類的幣，畫面都一樣：看得到的東西裡沒有真實價格、日期和幣名。 */
    @Test
    public void scaleDateAndCoinDoNotShow() {
        List<Bar> bars = P.fixture("SOLUSDT");
        List<Bar> other = new ArrayList<>();
        // 倍數用 2 的次方，浮點結果才會每一位都相同
        double k = 1 / 1024.0;
        for (Bar b : bars) {
            other.add(new Bar(b.openTime + 777 * P.DAY, b.open * k, b.high * k, b.low * k, b.close * k,
                    b.closeTime + 777 * P.DAY));
        }
        for (int t = 200; t < bars.size() - 30; t += 97) {
            Session a = open("SOLUSDT", bars, t), b = open("DOGEUSDT", other, t);
            assertEquals(visible(a), visible(b));
            while (!a.finished()) {
                a.step();
                b.step();
            }
            assertEquals(visible(a), visible(b));
            assertFalse(visible(a).contains("SOL"));
        }
    }

    /** 公開 API 的形狀：揭曉以外沒有任何地方回傳日線、時間、幣名或比例；題目不能從外面自己做。 */
    @Test
    public void publicApiHasNoBackDoor() {
        Set<String> methods = new TreeSet<>();
        for (Method m : Session.class.getDeclaredMethods()) {
            if (Modifier.isPublic(m.getModifiers())) methods.add(m.getName());
        }
        assertEquals("[answer, day, finished, question, reveal, step, steps, toString, verdict]", methods.toString());
        for (Class<?> c : new Class<?>[] {Session.class, Question.class, Verdict.class, Candle.class, Step.class,
                Reason.class}) {
            for (Constructor<?> x : c.getDeclaredConstructors()) {
                assertFalse(c.getName(), Modifier.isPublic(x.getModifiers()));
            }
            for (Field f : c.getFields()) {
                assertTrue(f.toString(), Modifier.isFinal(f.getModifiers()));
                assertFalse(f.toString(), f.getType() == long.class || f.getType() == String.class
                        || f.getType() == Bar.class);
            }
        }
        assertFalse(Modifier.isPublic(Scale.class.getModifiers()));
        // 題目連私有欄位都不能指回原始資料
        for (Field f : Question.class.getDeclaredFields()) {
            assertTrue(f.toString(), Modifier.isPublic(f.getModifiers()));
        }
        Session s = new Session("BTCUSDT", P.scene(110, 111), 220);
        assertThrows(UnsupportedOperationException.class, () -> s.question().candles.remove(0));
        assertThrows(UnsupportedOperationException.class, () -> s.steps().add(null));
        assertEquals("Session[Question[MAJOR], day 0]", s.toString());
    }
}
