package tw.tradegate.core.data;

import static org.junit.Assert.*;

import org.junit.Before;
import org.junit.Test;

import tw.tradegate.core.Fakes;
import tw.tradegate.core.Http;
import tw.tradegate.rules.Bars;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;

public class BinanceTest {
    static final long NOW = Instant.parse("2026-12-30T00:02:00Z").toEpochMilli();
    final Fakes.FakeClock clock = new Fakes.FakeClock();
    FakeBinance fake;
    Binance api;

    @Before
    public void setUp() {
        clock.now = NOW;
        fake = new FakeBinance(clock);
        api = new Binance(fake);
    }

    static String fixture(String name) throws Exception {
        try (InputStream in = BinanceTest.class.getResourceAsStream("/binance/" + name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    interface Call {
        Object run() throws Exception;
    }

    static void fails(ErrorKind kind, Call c) throws Exception {
        try {
            c.run();
        } catch (FetchException e) {
            assertEquals(kind, e.kind);
            return;
        }
        fail("應該要失敗：" + kind);
    }

    void reply(int code, String body) {
        fake.override.put("https", new Http.Response(code, body));
    }

    @Test
    public void realExchangeInfo() throws Exception {
        reply(200, fixture("info-AVAXUSDT.json"));
        SymbolInfo i = api.infoWithPermissions("AVAXUSDT");
        assertTrue(i.trading());
        assertEquals("AVAX", i.base);
        assertEquals("USDT", i.quote);
        assertEquals("0.01000000", i.filters.stepSize.toPlainString());
        assertEquals("5.00000000", i.filters.minNotional.toPlainString());
        assertFalse(i.stock() || i.leveraged());
        reply(200, fixture("info-TQQQBUSDT.json"));
        assertTrue(api.infoWithPermissions("TQQQBUSDT").stock());
    }

    @Test
    public void realKlinesKeepQuoteVolumeAndDropTheOpenBar() throws Exception {
        reply(200, fixture("klines-BTCUSDT-1d.json"));
        List<Candle> k = api.recentDaily("BTCUSDT", 1, 1798675199999L);
        assertEquals("收盤的最後一毫秒還不算收盤", 1, k.size());
        assertEquals(903088451.1434556, k.get(0).quoteVolume, 0);
        assertEquals(48074.98, k.get(0).bar.close, 0);
        assertEquals(2, api.recentDaily("BTCUSDT", 1, 1798675200000L).size());
    }

    @Test
    public void haltedBarWithEarlyCloseTimeIsNotClosedUntilItsDayEnds() throws Exception {
        reply(200, fixture("klines-MATICUSDT-last.json"));
        long halted = 1725937199999L;
        assertEquals(0, api.recentDaily("MATICUSDT", 1, halted + 1000).size());
        assertEquals(1, api.recentDaily("MATICUSDT", 1, 1725926400000L + FakeBinance.DAY).size());
    }

    @Test
    public void dailyAlwaysHasAThousandClosedBars() throws Exception {
        List<Candle> k = api.daily("BTCUSDT", NOW);
        assertTrue(k.size() >= 1000);
        assertEquals(Bars.Problem.OK, Bars.checkFresh(Candle.bars(k), FakeBinance.DAY, NOW));
        assertEquals(2, fake.count("klines"));
        assertEquals(1, fake.count("endTime="));
        assertTrue(api.h4("BTCUSDT", NOW).size() >= 200);
    }

    @Test
    public void youngCoinNeedsOnlyOnePage() throws Exception {
        fake.history.put("SUIUSDT", 150);
        assertEquals(150, api.daily("SUIUSDT", NOW).size());
        assertEquals(1, fake.count("klines"));
    }

    @Test
    public void chineseSymbolIsEncodedOnce() throws Exception {
        fake.prices.put("币安人生USDT", "0.60180000");
        assertEquals("币安人生USDT", api.info("币安人生USDT").symbol);
        assertTrue(fake.urls.get(0).contains("symbol=%E5%B8%81%E5%AE%89%E4%BA%BA%E7%94%9FUSDT&"));
    }

    @Test
    public void candidatesAreUsdtOnlyAndOneBadPriceStaysAlone() throws Exception {
        fake.prices.put("SOLUSDT", "oops");
        Map<String, Double> p = api.tradingPrices();
        assertEquals(8, p.size());
        assertTrue(p.containsKey("SOLUSDT"));
        assertNull(p.get("SOLUSDT"));
        assertEquals(100.5, p.get("BTCUSDT"), 0);
    }

    @Test
    public void errorKinds() throws Exception {
        Call c = () -> api.info("BTCUSDT");
        reply(451, "{\"code\":0,\"msg\":\"Service unavailable from a restricted location\"}");
        fails(ErrorKind.REGION_BLOCKED, c);
        reply(403, "<html>");
        fails(ErrorKind.REGION_BLOCKED, c);
        reply(429, "");
        fails(ErrorKind.RATE_LIMITED, c);
        reply(418, "");
        fails(ErrorKind.RATE_LIMITED, c);
        reply(400, "{\"code\":-1121,\"msg\":\"Invalid symbol.\"}");
        fails(ErrorKind.NOT_FOUND, c);
        reply(400, "{\"code\":-1100}");
        fails(ErrorKind.SERVER, c);
        reply(400, null);
        fails(ErrorKind.SERVER, c);
        reply(502, "x");
        fails(ErrorKind.SERVER, c);
        reply(200, "<html>登入 Wi-Fi</html>");
        fails(ErrorKind.MALFORMED, c);
        fake.override.put("https", null);
        fails(ErrorKind.OFFLINE, c);
    }

    @Test
    public void badNumbersFailInsteadOfBecomingZero() throws Exception {
        for (String bad : new String[]{"\"\"", "null", "\"NaN\"", "\"1e999\"", "\"0\"", "\"-1\"", "5"}) {
            reply(200, "[[1798502400000," + bad + ",\"2\",\"1\",\"1\",\"1\",1798588799999,\"1\"]]");
            fails(ErrorKind.MALFORMED, () -> api.h4("BTCUSDT", NOW));
            reply(200, "{\"symbol\":\"BTCUSDT\",\"price\":" + bad + "}");
            fails(ErrorKind.MALFORMED, () -> api.futuresPrice("BTCUSDT"));
        }
        reply(200, "[[1798502400000,\"1\"]]");
        fails(ErrorKind.MALFORMED, () -> api.daily("BTCUSDT", NOW));
        reply(200, "{\"serverTime\":\"soon\"}");
        fails(ErrorKind.MALFORMED, api::serverTime);
        reply(200, "[]");
        fails(ErrorKind.MALFORMED, api::tradingPrices);
    }

    @Test
    public void brokenFiltersDoNotHideTheStatus() throws Exception {
        reply(200, fixture("info-AVAXUSDT.json").replace("\"stepSize\": \"0.01000000\"", "\"stepSize\": \"0\""));
        SymbolInfo i = api.info("AVAXUSDT");
        assertTrue(i.trading());
        assertNull(i.filters);
        reply(200, fixture("info-AVAXUSDT.json").replace("\"isSpotTradingAllowed\": true", "\"isSpotTradingAllowed\": false"));
        assertFalse(api.info("AVAXUSDT").trading());
        reply(200, fixture("info-AVAXUSDT.json"));
        fails(ErrorKind.MALFORMED, () -> api.info("BTCUSDT"));
    }

    @Test
    public void fundingMustBeTheLastSevenDays() throws Exception {
        List<FundingRate> f = api.funding("BTCUSDT", NOW);
        assertEquals(21, f.size());
        assertEquals(0.0001, FundingRate.average7d(f, NOW), 1e-15);
        long newest = f.get(20).time, hour = 3_600_000L;
        assertNotNull(FundingRate.average7d(f, newest + 9 * hour));
        assertNull("最新一筆超過 9 小時", FundingRate.average7d(f, newest + 9 * hour + 1));

        reply(200, FakeBinance.funding("BTCUSDT", 20, NOW));
        fails(ErrorKind.MALFORMED, () -> api.funding("BTCUSDT", NOW));
        reply(200, FakeBinance.funding("BTCUSDT", 21, NOW - 24 * hour));
        fails(ErrorKind.MALFORMED, () -> api.funding("BTCUSDT", NOW));
        // 中間少一筆：有 21 筆但不是連續的
        org.json.JSONArray a = new org.json.JSONArray(FakeBinance.funding("BTCUSDT", 22, NOW));
        a.remove(10);
        reply(200, a.toString());
        fails(ErrorKind.MALFORMED, () -> api.funding("BTCUSDT", NOW));
        reply(200, FakeBinance.funding("BTCUSDT", 21, NOW).replaceFirst("0.00010000", ""));
        fails(ErrorKind.MALFORMED, () -> api.funding("BTCUSDT", NOW));
        reply(200, "[]");
        fails(ErrorKind.MALFORMED, () -> api.funding("BTCUSDT", NOW));
    }

    @Test
    public void futuresFiltersKeepOnlyWhatWasAsked() throws Exception {
        Map<String, tw.tradegate.rules.Filters> f = api.futuresFilters(List.of("BTCUSDT", "ETHUSDT"));
        assertEquals(2, f.size());
        assertEquals("50", f.get("BTCUSDT").minNotional.toPlainString());
        assertEquals("0.001", f.get("BTCUSDT").stepSize.toPlainString());
    }
}
