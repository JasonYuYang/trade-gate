package tw.tradegate.rules;

import static org.junit.Assert.*;

import java.util.Arrays;

import org.junit.Test;

public class CoinRulesTest {
    @Test
    public void defaultCoinsAreNeverBlocked() {
        for (String s : RuleConfig.TESTED) {
            String base = s.replace("USDT", "");
            assertFalse(CoinRules.STABLE.contains(base));
            assertFalse(CoinRules.STOCKS.contains(base));
        }
        assertEquals(131, CoinRules.STOCKS.size());
        assertTrue(CoinRules.STOCKS.contains("SQQQB"));
        // 名字像股票或槓桿代幣、其實是一般的幣
        for (String ok : new String[] {"SHIB", "ARB", "BNB", "JUP", "SYRUP", "TRB"}) assertFalse(CoinRules.STOCKS.contains(ok));
    }

    @Test
    public void stableByBehaviour() {
        double[] flat = new double[90];
        Arrays.fill(flat, 1.0);
        flat[10] = 1.02;
        assertTrue(CoinRules.looksStable(flat));
        flat[10] = 1.03;
        assertFalse(CoinRules.looksStable(flat));
        assertFalse(CoinRules.looksStable(new double[89]));
        for (String s : RuleConfig.TESTED) {
            double[] c = T.fixture(s).stream().mapToDouble(b -> b.close).toArray();
            assertFalse(CoinRules.looksStable(c));
        }
    }

    @Test
    public void medianOfOddAndEven() {
        assertEquals(2, CoinRules.median(new double[] {3, 1, 2}), 0);
        assertEquals(2.5, CoinRules.median(new double[] {4, 1, 2, 3}), 0);
    }
}
