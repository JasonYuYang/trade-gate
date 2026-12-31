package tw.tradegate.core.board;

import static org.junit.Assert.*;

import org.junit.Before;
import org.junit.Test;

import tw.tradegate.core.ledger.Ledger;
import tw.tradegate.core.ledger.LedgerWords;
import tw.tradegate.core.ledger.OpenRequest;
import tw.tradegate.core.ledger.Trade;
import tw.tradegate.core.ledger.TradeForm;
import tw.tradegate.core.ledger.TradeForm.Field;
import tw.tradegate.core.ledger.Violation;
import tw.tradegate.rules.Allocator;
import tw.tradegate.rules.Direction;
import tw.tradegate.rules.Gate;
import tw.tradegate.rules.Market;
import tw.tradegate.rules.RuleConfig;
import tw.tradegate.rules.Strategy;

import java.math.BigDecimal;
import java.util.List;
import java.util.Set;

/** 表單帶入、檢查和存檔前的違規提醒。 */
public class TradeFormTest {
    static final long NOW = BoardTest.NOW;
    static final List<String> LIST = List.of("SOLUSDT", "BTCUSDT", "XRPUSDT");

    final BoardTest t = new BoardTest();
    Ledger ledger;

    @Before
    public void setUp() {
        t.setUp();
        ledger = new Ledger(t.kv, t.clock);
        t.up.add("SOLUSDT");
        t.price(103, "SOLUSDT");
    }

    private Board.Row row(String symbol) {
        return t.board(LIST.toArray(new String[0])).rows.get(LIST.indexOf(symbol));
    }

    private TradeForm.Checked check(TradeForm f, Board.Row r) {
        return f.check(t.clock.now, LIST, r == null ? null : f.filters(r.coin), ledger.account(null));
    }

    private static List<Violation.Kind> kinds(Trade t) {
        return t.violations.stream().map(v -> v.kind).collect(java.util.stream.Collectors.toList());
    }

    @Test
    public void todaysPlanCanBeSavedAsIsWithoutViolations() {
        // 各種價位都試：止損的進位不能讓照計畫開的單變成「部位太大」
        for (String price : new String[] {"103", "102.7", "103.21", "103.123456"}) {
            t.price(Double.parseDouble(price), "SOLUSDT");
            t.clock.now += 60_000 * 30;
            Board.Row r = row("SOLUSDT");
            TradeForm f = TradeForm.from(r, Strategy.MID, t.settings);
            assertTrue(f.planned);
            assertEquals("10000", f.equity);
            assertEquals("0.5", f.risk);
            assertEquals(new BigDecimal(price), new BigDecimal(f.entry));
            assertEquals(Gate.Decision.OPEN, f.gate);
            assertEquals(Allocator.Outcome.OPEN, f.allocation);
            TradeForm.Checked c = check(f, r);
            assertEquals(java.util.Map.of(), c.errors);
            assertEquals(price, List.of(), ledger.previewOpen(c.request).violations);
            assertNull(LedgerWords.warning(ledger.previewOpen(c.request).violations));
        }
    }

    @Test
    public void halfPlanHalvesTheRiskOnce() {
        t.fake.calendar = t.fake.calendar.replaceFirst("\"events\":\\[", "\"events\":[{\"type\":\"CPI\",\"at\":\"2026-12-30T13:30:00Z\"},");
        Board.Row r = row("SOLUSDT");
        TradeForm f = TradeForm.from(r, Strategy.MID, t.settings);
        assertEquals(Gate.Decision.HALF, f.gate);
        Trade saved = ledger.open(check(f, r).request);
        assertEquals(0.0025, saved.risk, 1e-12);
        assertEquals(List.of(), saved.violations);
    }

    @Test
    public void manualEntryIsRecordedAsNoSignal() {
        TradeForm f = TradeForm.from(row("XRPUSDT"), Strategy.MID, t.settings);
        assertFalse(f.planned);
        f.entry = "１００";
        f.stop = "９５．５";
        f.qty = "1";
        OpenRequest q = check(f, row("XRPUSDT")).request;
        assertEquals(new BigDecimal("95.5"), q.stop);
        assertEquals(Gate.Decision.NO_OPEN, q.gate);
        assertEquals("這筆會記成違規：守門說不開，或沒有當天的訊號", LedgerWords.warning(ledger.previewOpen(q).violations));
    }

    @Test
    public void biggerSizeWarnsAndStillSaves() {
        Board.Row r = row("SOLUSDT");
        TradeForm f = TradeForm.from(r, Strategy.MID, t.settings);
        f.qty = new BigDecimal(f.qty).add(BigDecimal.ONE).toPlainString();
        Trade saved = ledger.open(check(f, r).request);
        assertEquals(List.of(Violation.Kind.SIZE_ABOVE_COMPUTED), kinds(saved));
    }

    /** 訊號只在那根收盤到下一根收盤之間算數：補登更早的時間、或表單放到隔天才存，都不算有訊號。 */
    @Test
    public void signalOnlyCoversItsOwnBar() {
        TradeForm f = TradeForm.from(row("SOLUSDT"), Strategy.MID, t.settings);
        assertEquals(Gate.Decision.OPEN, f.gateAt(f.signalAt));
        assertEquals(Gate.Decision.NO_OPEN, f.gateAt(f.signalAt - 1));
        assertEquals(Gate.Decision.OPEN, f.gateAt(f.signalAt + RuleConfig.DAY_MS - 1));
        assertEquals(Gate.Decision.NO_OPEN, f.gateAt(f.signalAt + RuleConfig.DAY_MS));
        f.at = f.signalAt - 1;
        OpenRequest q = check(f, null).request;
        assertNull(q.signalClose);
        assertNull(q.allocation);
    }

    @Test
    public void everyBadFieldIsNamed() {
        TradeForm f = new TradeForm();
        assertEquals(Set.of(Field.SYMBOL, Field.ENTRY, Field.STOP, Field.QTY, Field.EQUITY, Field.RISK, Field.REWARD_RISK),
                check(f, null).errors.keySet());
        f = TradeForm.manual(t.settings);
        f.symbol = "SOLUSDT";
        f.entry = "100";
        f.stop = "100";
        f.qty = "0,5";
        f.at = t.clock.now + 1;
        assertEquals(Set.of(Field.STOP, Field.QTY, Field.TIME), check(f, null).errors.keySet());
        assertEquals("做多的止損要低於進場價", check(f, null).errors.get(Field.STOP));
        f.direction = Direction.SHORT;
        assertTrue(check(f, null).errors.containsKey(Field.DIRECTION));
        f.symbol = "NOPEUSDT";
        assertTrue(check(f, null).errors.get(Field.SYMBOL).contains("觀察清單"));
    }

    @Test
    public void longTermNeedsNoStop() {
        TradeForm f = TradeForm.from(row("BTCUSDT"), Strategy.LONG_TERM, t.settings);
        assertFalse(f.entry.isEmpty());
        f.qty = "0.01";
        f.stop = f.risk = f.rewardRisk = "";
        Trade saved = ledger.open(check(f, row("BTCUSDT")).request);
        assertEquals(Market.SPOT, saved.market);
        assertNull(saved.currentStop());
        assertEquals(List.of(), saved.violations);
        f.symbol = "SOLUSDT";
        assertTrue(check(f, null).errors.containsKey(Field.DIRECTION));
    }

    @Test
    public void typedTextSurvivesSaveAndRestore() {
        TradeForm f = TradeForm.from(row("SOLUSDT"), Strategy.MID, t.settings);
        f.entry = "1,2";
        f.note = "打到一半 😀";
        f.at = 5L;
        assertEquals(f.save(), TradeForm.restore(f.save()).save());
        assertEquals("1,2", TradeForm.restore(f.save()).entry);
        TradeForm m = new TradeForm();
        assertEquals(m.save(), TradeForm.restore(m.save()).save());
        assertFalse(TradeForm.restore(m.save()).planned);
    }

    /** 打錯好幾個零也要馬上回來，不能卡住畫面。 */
    @Test(timeout = 5_000)
    public void absurdNumbersDoNotHang() {
        Board.Row r = row("SOLUSDT");
        TradeForm f = TradeForm.from(r, Strategy.MID, t.settings);
        for (String e : new String[] {"0.0000000001", "1", "99999999999999999999"}) {
            for (String s : new String[] {"0.00000000001", "0.99", "9999999999999999999"}) {
                for (String q : new String[] {"0.0000001", "1", "99999999999999999999"}) {
                    for (String k : new String[] {"0.0000001", "0.5", "100"}) {
                        f.entry = e;
                        f.stop = s;
                        f.equity = q;
                        f.risk = k;
                        f.size(f.filters(r.coin), ledger.account(null), t.clock.now);
                    }
                }
            }
        }
    }
}
