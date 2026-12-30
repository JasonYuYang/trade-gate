package tw.tradegate.core.ledger;

import static org.junit.Assert.*;

import org.junit.Test;

import tw.tradegate.rules.Direction;
import tw.tradegate.rules.Strategy;

import java.math.BigDecimal;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

public class LedgerWordsTest {
    @Test
    public void numbersFromText() {
        assertEquals(new BigDecimal("1234.5"), Amounts.parse(" 1,234.5 "));
        assertEquals(new BigDecimal("1234.5"), Amounts.parse("１，２３４．５"));
        assertEquals(new BigDecimal("0.00001234"), Amounts.parse("0.00001234"));
        assertEquals(new BigDecimal("5"), Amounts.parse("5."));
        assertEquals(new BigDecimal(".5"), Amounts.parse(".5"));
        assertNull(Amounts.parse("　"));
        assertNull(Amounts.parse(null));
        for (String bad : new String[] {"0", "0.0", "-1", "1e9", "0,5", "12,34", "1,2345", "1.2.3", "abc", ".", "1 2", "٣", "+1", "NaN"}) {
            try {
                fail(bad + " → " + Amounts.parse(bad));
            } catch (NumberFormatException expected) {
                assertNotNull(LedgerWords.numberProblem(bad));
            }
        }
        assertEquals("還沒填", LedgerWords.numberProblem(""));
        assertNull(LedgerWords.numberProblem("1,000"));
    }

    @Test
    public void prefilledStopIsRoundedTowardsEntry() {
        assertEquals("47123.5", Amounts.stop(47123.41, true));
        assertEquals("47123.4", Amounts.stop(47123.41, false));
        assertEquals("0.0000123457", Amounts.stop(0.00001234561, true));
        assertEquals("100", Amounts.stop(100, true));
    }

    @Test
    public void everyCodeHasItsOwnPlainText() {
        List<String> all = new ArrayList<>();
        for (LedgerException.Code c : LedgerException.Code.values()) all.add(LedgerWords.error(c));
        for (Violation.Kind k : Violation.Kind.values()) all.add(LedgerWords.violation(k));
        assertEquals("沒有兩個說一樣的話", all.size(), new HashSet<>(all).size());
        for (LedgerException.Code c : LedgerException.Code.values()) all.add(LedgerWords.importError(c));
        for (Trade.ExitReason r : Trade.ExitReason.values()) all.add(LedgerWords.exitReason(r));
        for (Strategy s : Strategy.values()) all.add(LedgerWords.thresholds(s, s == Strategy.MID));
        all.add(LedgerWords.PUT_ON_EXCHANGE);
        all.add(LedgerWords.R_MEANING);
        all.add(LedgerWords.RESTART);
        for (String s : all) for (String bad : new String[] {"推薦", "必賺", "勝率高", "_"}) assertFalse(s, s.contains(bad));
    }

    @Test
    public void profitAndLossAlwaysHaveWords() {
        assertEquals("▲ 賺 1,234.5 USDT", LedgerWords.money(new BigDecimal("1234.5")));
        assertEquals("▼ 賠 0.51 USDT", LedgerWords.money(new BigDecimal("-0.505")));
        assertEquals("▼ 賠不到 0.01 USDT", LedgerWords.money(new BigDecimal("-0.004")));
        assertEquals("打平", LedgerWords.money(BigDecimal.ZERO));
        assertEquals("▲ 賺 2 倍風險", LedgerWords.r(2.0));
        L l = new L();
        Trade t = l.ledger.open(L.mid("SOLUSDT"));
        assertTrue(LedgerWords.result(t, L.d("120")), LedgerWords.result(t, L.d("120")).startsWith("▲ 賺 "));
        assertFalse(LedgerWords.result(l.ledger.open(L.longTerm("BTCUSDT")), L.d("120")).contains("倍"));
    }

    @Test
    public void thresholdsShowWhichSetAndNumbers() {
        assertEquals("回撤 13% 減半，22% 或連虧超過 19 筆停手（一般的一組）", LedgerWords.thresholds(Strategy.MID, false));
        assertTrue(LedgerWords.thresholds(Strategy.MID, true).startsWith("回撤 6.5% 減半，11% 或連虧超過 11 筆停手（較嚴"));
        assertEquals("回撤 10% 減半，20% 或連虧超過 13 筆停手", LedgerWords.thresholds(Strategy.SHORT, false));
        assertEquals("回撤 17% 減半，33% 停手", LedgerWords.thresholds(Strategy.LONG_TERM, false));
    }

    @Test
    public void yearIsShownOnlyWhenDifferent() {
        ZoneId tw = ZoneId.of("Asia/Taipei");
        long t = 1_798_704_000_000L; // 台北 2026-12-31 16:00
        assertEquals("12/31 16:00", LedgerWords.when(t, t + 1, tw));
        assertEquals("2026/12/31 16:00", LedgerWords.when(t, t + 24 * L.HOUR, tw));
    }

    @Test
    public void conflictsAreListed() {
        L a = new L(), b = new L();
        a.ledger.open(L.mid("SOLUSDT"));
        b.ledger.open(L.mid("SOLUSDT"));
        a.ledger.open(L.mid("XRPUSDT"));
        List<String> out = LedgerWords.report(b.ledger.previewImport(a.ledger.exportJson(null)), false);
        assertEquals("會加入 1 筆，0 筆和手機上一樣，略過。", out.get(0));
        assertEquals("・SOL：手機上已有這個幣未結束的單", out.get(2));
        assertEquals("做空的止損要高於進場價", LedgerWords.stopSide(Direction.SHORT));
    }
}
