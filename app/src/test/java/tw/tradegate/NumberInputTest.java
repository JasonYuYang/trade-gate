package tw.tradegate;

import static org.junit.Assert.*;

import org.junit.Test;

public class NumberInputTest {
    private static void ok(double want, NumberInput n) {
        assertNull(n.error);
        assertEquals(want, n.value, 0);
    }

    private static void bad(String part, NumberInput n) {
        assertNull(n.value);
        assertTrue(n.error, n.error.contains(part));
    }

    @Test public void equity() {
        ok(10_000, NumberInput.equity("10,000"));
        ok(10_000, NumberInput.equity(" １０，０００ "));
        ok(1_234_567.5, NumberInput.equity("1,234,567.5"));
        ok(300, NumberInput.equity("300."));
        ok(0.5, NumberInput.equity(".5"));
        bad("大於 0", NumberInput.equity("0"));
        bad("大於 0", NumberInput.equity("０.００"));
        bad("大於 0", NumberInput.equity("-5"));
        bad("大於 0", NumberInput.equity("－５"));
        bad("千分位", NumberInput.equity("1,5"));
        bad("千分位", NumberInput.equity("10,00"));
        for (String s : new String[] {"abc", "1e5", "NaN", "Infinity", "1.2.3", ".", "一萬", "--5", "٣"}) {
            bad("看不懂", NumberInput.equity(s));
        }
        bad("太大", NumberInput.equity("9999999999999"));
        // 留白是「還沒填」，不是錯
        assertNull(NumberInput.equity("  ").error);
        assertNull(NumberInput.equity("").value);
    }

    @Test public void risk() {
        ok(0.005, NumberInput.risk("0.5"));
        ok(0.005, NumberInput.risk("０．５％"));
        assertNull(NumberInput.risk("1").warning);
        assertTrue(NumberInput.risk("1.01").warning.contains("短期"));
        assertFalse(NumberInput.risk("2").warning.contains("中期"));
        // 超過上限不自動調低，照存並說明
        ok(0.03, NumberInput.risk("3"));
        assertTrue(NumberInput.risk("3").warning.contains("中期上限 2%"));
        bad("請填", NumberInput.risk(""));
        bad("請填", NumberInput.risk("%"));
        bad("大於 0", NumberInput.risk("0"));
        bad("大於 0", NumberInput.risk("-1"));
        bad("至少", NumberInput.risk("0.001"));
        bad("100%", NumberInput.risk("100"));
    }

    @Test public void rewardRisk() {
        ok(2, NumberInput.rewardRisk("2"));
        ok(3.5, NumberInput.rewardRisk("３.５倍"));
        assertNull(NumberInput.rewardRisk("5").warning);
        assertNotNull(NumberInput.rewardRisk("1.9").warning);
        assertNotNull(NumberInput.rewardRisk("5.1").warning);
        bad("請填", NumberInput.rewardRisk(""));
        bad("太大", NumberInput.rewardRisk("1000"));
    }

    @Test public void savedValuesReadBackTheSame() {
        assertEquals("10000000", NumberInput.show(1e7));
        assertEquals("", NumberInput.show(null));
        assertEquals("0.5", NumberInput.showPercent(0.005));
        for (String s : new String[] {"0.5", "0.35", "1.1", "2"}) {
            assertEquals(s, NumberInput.showPercent(NumberInput.risk(s).value));
        }
    }
}
