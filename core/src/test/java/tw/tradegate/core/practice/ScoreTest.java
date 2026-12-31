package tw.tradegate.core.practice;

import static org.junit.Assert.*;

import org.junit.Test;

import tw.tradegate.core.Fakes.MemoryKv;
import tw.tradegate.core.Kv;

public class ScoreTest {
    private static Verdict signal(Choice c) {
        return new Session("BTCUSDT", P.scene(110, 111), 220).answer(c);
    }

    private static Verdict other(Choice c) {
        return new Session("SOLUSDT", P.scene(90, 88), 220).answer(c);
    }

    private static void check(Score s, int a, int b, int c, int d) {
        assertArrayEquals(new int[] {a, b, c, d},
                new int[] {s.signalMatched(), s.signalMissed(), s.otherMatched(), s.otherMissed()});
    }

    @Test
    public void countsBySignalAndSurvivesReload() {
        MemoryKv kv = new MemoryKv();
        Score s = new Score(kv);
        check(s, 0, 0, 0, 0);
        s.add(signal(Choice.LONG));
        s.add(signal(Choice.NONE));
        s.add(signal(Choice.SHORT));
        s.add(other(Choice.NONE));
        s.add(other(Choice.SHORT));
        check(s, 1, 2, 1, 1);
        check(new Score(kv), 1, 2, 1, 1);
        s.reset();
        check(new Score(kv), 0, 0, 0, 0);
    }

    @Test
    public void unreadableDataIsReported() {
        for (String bad : new String[] {"", "{}", "x", "{\"signalMatched\":-1}"}) {
            MemoryKv kv = new MemoryKv();
            kv.put(Score.KEY, bad);
            Score s = new Score(kv);
            assertTrue(bad, s.unreadable());
            check(s, 0, 0, 0, 0);
            s.add(signal(Choice.LONG));
            assertFalse(new Score(kv).unreadable());
        }
        assertFalse(new Score(new MemoryKv()).unreadable());
    }

    @Test
    public void failedWriteChangesNothing() {
        Score s = new Score(new Kv() {
            @Override
            public String get(String key) {
                return null;
            }

            @Override
            public void put(String key, String value) {
                throw new RuntimeException("disk full");
            }
        });
        assertThrows(RuntimeException.class, () -> s.add(signal(Choice.LONG)));
        check(s, 0, 0, 0, 0);
    }
}
