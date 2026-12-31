package tw.tradegate.core.watch;

import static org.junit.Assert.*;

import org.json.JSONArray;
import org.junit.Before;
import org.junit.Test;

import tw.tradegate.core.Fakes;
import tw.tradegate.core.Http;
import tw.tradegate.core.data.Binance;
import tw.tradegate.core.data.CoinStore;
import tw.tradegate.core.data.ErrorKind;
import tw.tradegate.core.data.FakeBinance;
import tw.tradegate.core.watch.AddCheck.Kind;
import tw.tradegate.core.watch.AddCheck.WarningKind;
import tw.tradegate.rules.RuleConfig;

import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

public class AddCheckTest {
    final Fakes.FakeClock clock = new Fakes.FakeClock();
    final Fakes.MemoryKv kv = new Fakes.MemoryKv();
    final FakeBinance fake = new FakeBinance(clock);
    final CoinStore store = new CoinStore(kv, clock);
    final Watchlist list = new Watchlist(kv);
    final AddCheck check = new AddCheck(new Binance(fake), store);

    @Before
    public void setUp() {
        clock.now = Instant.parse("2026-12-30T05:00:00Z").toEpochMilli();
        for (String s : new String[]{"ADAUSDT", "USDCUSDT", "NEWUSDT", "WBTCUSDT", "TQQQBUSDT"}) fake.prices.put(s, "1.0");
    }

    AddCheck.Verdict run(String symbol) {
        return check.check(symbol, list.symbols());
    }

    static Map<WarningKind, AddCheck.Warning> warnings(AddCheck.Verdict v) {
        Map<WarningKind, AddCheck.Warning> m = new EnumMap<>(WarningKind.class);
        for (AddCheck.Warning w : v.warnings) m.put(w.kind, w);
        return m;
    }

    @Test
    public void normalCoinIsAddableButUntested() {
        AddCheck.Verdict v = run("ADAUSDT");
        assertEquals(Kind.OK, v.kind);
        assertEquals(java.util.Set.of(WarningKind.UNTESTED), warnings(v).keySet());
        assertEquals(Watchlist.Change.OK, list.add(v));
        assertEquals(Kind.DUPLICATE, run("ADAUSDT").kind);
        list.remove("SOLUSDT", List.of());
        assertTrue("測過的幣沒有這個警告", run("SOLUSDT").warnings.isEmpty());
    }

    @Test
    public void unknownTextNeverReachesAUrl() {
        assertEquals(Kind.NOT_FOUND, run("NOPE&limit=1USDT").kind);
        assertEquals(Kind.NOT_FOUND, run("adausdt").kind);
        assertEquals(0, fake.count("NOPE"));
        assertEquals(0, fake.count("exchangeInfo"));
    }

    @Test
    public void haltedOrGoneSinceTheListWasRead() {
        run("ADAUSDT");
        fake.statuses.put("ADAUSDT", "BREAK");
        AddCheck.Verdict v = run("ADAUSDT");
        assertEquals(Kind.NOT_TRADING, v.kind);
        assertEquals("BREAK", v.status);
        assertFalse(v.addable());
        fake.override.put("exchangeInfo", new Http.Response(400, "{\"code\":-1121,\"msg\":\"Invalid symbol.\"}"));
        assertEquals(Kind.NOT_FOUND, run("ADAUSDT").kind);
    }

    @Test
    public void refusedKinds() {
        assertEquals(Kind.STABLECOIN, run("USDCUSDT").kind);
        assertEquals(Kind.STOCK, run("TQQQBUSDT").kind);
        fake.permissions.put("NEWUSDT", "[\"SPOT\",\"TRD_GRP_261\"]");
        assertEquals("名單外的股票看權限", Kind.STOCK, run("NEWUSDT").kind);
        fake.permissions.put("NEWUSDT", "[\"LEVERAGED\"]");
        assertEquals(Kind.LEVERAGED, run("NEWUSDT").kind);
    }

    @Test
    public void unlistedStablecoinIsCaughtByItsPrice() {
        JSONArray a = new JSONArray();
        long today = Math.floorDiv(clock.now, FakeBinance.DAY) * FakeBinance.DAY;
        for (int i = 200; i >= 0; i--) {
            long t = today - i * FakeBinance.DAY;
            a.put(new JSONArray().put(t).put("1.0").put("1.01").put("0.99").put(i % 2 == 0 ? "1.001" : "0.999")
                    .put("1").put(t + FakeBinance.DAY - 1).put("90000000").put(1).put("1").put("1").put("0"));
        }
        fake.override.put("klines?symbol=NEWUSDT", new Http.Response(200, a.toString()));
        assertEquals(Kind.STABLECOIN, run("NEWUSDT").kind);
    }

    @Test
    public void warningsCarryTheNumbers() {
        fake.history.put("NEWUSDT", 170);
        fake.volume.put("NEWUSDT", "123456.50000000");
        Map<WarningKind, AddCheck.Warning> w = warnings(run("NEWUSDT"));
        assertEquals(30, w.get(WarningKind.SHORT_HISTORY).number, 0);
        assertEquals(123456.5, w.get(WarningKind.LOW_VOLUME).number, 0);
        fake.history.put("NEWUSDT", 200);
        assertFalse(warnings(run("NEWUSDT")).containsKey(WarningKind.SHORT_HISTORY));
        fake.history.put("NEWUSDT", 0);
        w = warnings(run("NEWUSDT"));
        assertEquals(200, w.get(WarningKind.SHORT_HISTORY).number, 0);
        assertFalse("沒有成交額就不說", w.containsKey(WarningKind.LOW_VOLUME));
        fake.volume.put("ADAUSDT", "1000000");
        assertFalse("剛好 100 萬不警告", warnings(run("ADAUSDT")).containsKey(WarningKind.LOW_VOLUME));
        assertEquals("BTC", warnings(run("WBTCUSDT")).get(WarningKind.TRACKS).text);
    }

    @Test
    public void offlineCannotBeAdded() {
        run("ADAUSDT"); // 名單已經有快取
        fake.override.put("https", null);
        AddCheck.Verdict v = run("ADAUSDT");
        assertEquals(Kind.CANNOT_CHECK, v.kind);
        assertEquals(ErrorKind.OFFLINE, v.error);
        assertEquals(Watchlist.Change.NOT_CHECKED, list.add(v));
        assertEquals(RuleConfig.TESTED, list.symbols());
        fake.override.clear();
        fake.override.put("klines", new Http.Response(200, "{}"));
        assertEquals("查到一半失敗也不能加", ErrorKind.MALFORMED, run("ADAUSDT").error);
    }

    @Test
    public void rateLimitIsRespected() {
        fake.override.put("https", new Http.Response(429, ""));
        assertEquals(ErrorKind.RATE_LIMITED, run("ADAUSDT").error);
        fake.urls.clear();
        assertEquals(Kind.CANNOT_CHECK, run("ADAUSDT").kind);
        assertTrue(fake.urls.isEmpty());
    }

    @Test
    public void fullListIsSaidWithoutAnyRequest() {
        List<String> twenty = new ArrayList<>();
        for (int i = 0; i < 20; i++) twenty.add("C" + i + "USDT");
        assertEquals(Kind.LIST_FULL, check.check("ADAUSDT", twenty).kind);
        assertTrue(fake.urls.isEmpty());
    }
}
