package tw.tradegate.core.watch;

import static org.junit.Assert.*;

import org.json.JSONArray;
import org.junit.Test;

import tw.tradegate.core.Fakes;
import tw.tradegate.core.watch.Watchlist.Change;
import tw.tradegate.rules.RuleConfig;

import java.util.ArrayList;
import java.util.List;

public class WatchlistTest {
    static final List<String> NONE = List.of();
    final Fakes.MemoryKv kv = new Fakes.MemoryKv();
    final Watchlist w = new Watchlist(kv);

    static AddCheck.Verdict ok(String symbol) {
        return AddCheck.Verdict.of(symbol, AddCheck.Kind.OK);
    }

    void fill() {
        for (int i = w.symbols().size(); i < 20; i++) assertEquals(Change.OK, w.add(ok("C" + i + "USDT")));
    }

    @Test
    public void defaultsThenSurvivesReopening() {
        assertEquals(RuleConfig.TESTED, w.symbols());
        assertEquals(Change.OK, w.add(ok("ADAUSDT")));
        assertEquals(Change.OK, w.remove("SUIUSDT", NONE).change);
        List<String> after = new Watchlist(kv).symbols();
        assertEquals(8, after.size());
        assertEquals("ADAUSDT", after.get(7));
        assertFalse(after.contains("SUIUSDT"));
        assertFalse(w.broken());
    }

    @Test
    public void duplicateLimitAndUnchecked() {
        assertEquals(Change.DUPLICATE, w.add(ok("BTCUSDT")));
        assertEquals(Change.NOT_CHECKED, w.add(AddCheck.Verdict.of("ADAUSDT", AddCheck.Kind.CANNOT_CHECK)));
        fill();
        assertEquals(Change.FULL, w.add(ok("ADAUSDT")));
        assertEquals(20, w.symbols().size());
    }

    @Test
    public void reorderChangesPriority() {
        assertEquals(Change.OK, w.moveUp("SOLUSDT"));
        assertEquals(List.of("BTCUSDT", "SOLUSDT", "ETHUSDT"), w.symbols().subList(0, 3));
        w.moveDown("BTCUSDT");
        assertEquals("SOLUSDT", w.symbols().get(0));
        w.moveTo("AVAXUSDT", 0);
        w.moveTo("SOLUSDT", 99);
        assertEquals("AVAXUSDT", w.symbols().get(0));
        assertEquals("SOLUSDT", new Watchlist(kv).symbols().get(7));
        assertEquals(Change.OK, w.moveUp("AVAXUSDT"));
        assertEquals("AVAXUSDT", w.symbols().get(0));
        assertEquals(Change.NOT_IN_LIST, w.moveUp("ADAUSDT"));
    }

    @Test
    public void undoPutsItBackWhereItWas() {
        Watchlist.Removed r = w.remove("SOLUSDT", NONE);
        assertEquals(7, w.symbols().size());
        assertEquals(Change.OK, w.undo(r));
        assertEquals(RuleConfig.TESTED, w.symbols());
        assertEquals(Change.DUPLICATE, w.undo(r));
        r = w.remove("SOLUSDT", NONE);
        fill();
        assertEquals(Change.FULL, w.undo(r));
    }

    @Test
    public void heldCoinCannotBeRemoved() {
        Watchlist.Removed r = w.remove("SOLUSDT", List.of("SOLUSDT"));
        assertEquals(Change.HELD, r.change);
        assertTrue(w.symbols().contains("SOLUSDT"));
        assertEquals(Change.HELD, w.undo(r));
        assertEquals(Change.NOT_IN_LIST, w.remove("ADAUSDT", NONE).change);
    }

    @Test
    public void emptyListIsNotTheDefault() {
        for (String s : RuleConfig.TESTED) w.remove(s, NONE);
        assertTrue(new Watchlist(kv).symbols().isEmpty());
        assertFalse(w.broken());
    }

    @Test
    public void corruptedListIsKeptAndReported() {
        kv.put("watchlist", "[\"SOLUS");
        assertEquals(RuleConfig.TESTED, w.symbols());
        assertTrue(w.broken());
        assertEquals("[\"SOLUS", w.brokenText());
        assertEquals("還沒確認前不覆蓋", "[\"SOLUS", kv.get("watchlist"));
        w.acknowledge();
        assertFalse(w.broken());
        assertEquals("[\"SOLUS", w.brokenText());
        // 部分讀得懂就用讀得懂的；第二份備份不蓋掉第一份
        kv.put("watchlist", "[\"ADAUSDT\",7,\"sol usdt\"]");
        assertEquals(List.of("ADAUSDT"), w.symbols());
        assertTrue(w.broken());
        assertEquals("[\"SOLUS", kv.get("watchlist.broken"));
        assertEquals("[\"ADAUSDT\",7,\"sol usdt\"]", w.brokenText());
    }

    @Test
    public void exportThenImport() {
        w.moveTo("DOGEUSDT", 0);
        String text = w.exportJson().toString();
        Watchlist other = new Watchlist(new Fakes.MemoryKv());
        assertTrue(other.importJson(new JSONArray(text), NONE).ok);
        assertEquals(w.symbols(), other.symbols());
    }

    @Test
    public void importValidatesDedupesAndKeepsHeld() {
        Watchlist.Imported r = w.importJson(new JSONArray("[\"ADAUSDT\",\"ADAUSDT\",\"adausdt\",\"X&Y=1USDT\",5,"
                + "null,\"USDCUSDT\",\"TQQQBUSDT\",\"币安人生USDT\"]"), List.of("SOLUSDT"));
        assertTrue(r.ok);
        assertEquals(List.of("ADAUSDT", "币安人生USDT", "SOLUSDT"), w.symbols());
        assertEquals(List.of("SOLUSDT"), r.keptHeld);
        assertEquals(6, r.rejected.size());
        assertFalse(w.importJson(new JSONArray("[1,2]"), NONE).ok);
        assertFalse(w.importJson(null, NONE).ok);
        assertEquals(3, w.symbols().size());
    }

    @Test
    public void importStopsAtTwentyButHeldAlwaysFits() {
        JSONArray a = new JSONArray();
        for (int i = 0; i < 25; i++) a.put("C" + i + "USDT");
        Watchlist.Imported r = w.importJson(a, List.of("SOLUSDT", "C24USDT"));
        List<String> list = new ArrayList<>(w.symbols());
        assertEquals(20, list.size());
        assertEquals("C17USDT", list.get(17));
        assertEquals(List.of("C24USDT", "SOLUSDT"), list.subList(18, 20));
        assertEquals(6, r.rejected.size());
    }
}
