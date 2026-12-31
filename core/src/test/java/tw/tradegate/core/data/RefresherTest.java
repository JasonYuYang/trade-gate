package tw.tradegate.core.data;

import static org.junit.Assert.*;

import org.junit.Before;
import org.junit.Test;

import tw.tradegate.core.Fakes;
import tw.tradegate.core.Http;
import tw.tradegate.rules.Bars;
import tw.tradegate.rules.CoinCheck;
import tw.tradegate.rules.RuleConfig;

import java.time.Instant;
import java.util.List;

public class RefresherTest {
    static final long NOW = Instant.parse("2026-12-30T00:02:00Z").toEpochMilli();
    static final long MIN = 60_000, HOUR = 60 * MIN, DAY = 24 * HOUR;

    final Fakes.FakeClock phone = new Fakes.FakeClock(), server = new Fakes.FakeClock();
    final Fakes.MemoryKv kv = new Fakes.MemoryKv();
    final FakeBinance fake = new FakeBinance(server);
    final CoinStore store = new CoinStore(kv, phone);
    final CalendarStore calendar = new CalendarStore(kv);
    final Refresher refresher = new Refresher(store, calendar, fake, phone);

    @Before
    public void setUp() {
        at(NOW);
    }

    void at(long t) {
        phone.now = server.now = t;
    }

    Refresher.Result refresh(String... symbols) {
        fake.urls.clear();
        return refresher.refresh(List.of(symbols), phone.now + 5 * MIN, new CoinStore.Run());
    }

    CoinCheck.Result judge(String symbol) {
        CoinStore reopened = new CoinStore(kv, phone);
        Snapshot s = Snapshot.load(reopened, calendar, List.of(symbol));
        return CoinCheck.evaluate(s.input(s.coins.get(0)));
    }

    static void noSignal(CoinCheck.Result r) {
        assertEquals(CoinCheck.Kind.NO_DATA, r.mid.kind);
        assertNotEquals(CoinCheck.Kind.SIGNAL, r.shortTerm.kind);
    }

    @Test
    public void everythingSurvivesReopening() {
        Refresher.Result r = refresh("BTCUSDT", "SOLUSDT");
        assertEquals(Refresher.Outcome.DONE, r.outcome);
        assertTrue(r.failed.isEmpty());
        CoinData btc = new CoinStore(kv, phone).load("BTCUSDT");
        assertEquals(CoinData.Block.NONE, btc.block(NOW));
        assertTrue(btc.daily.value.size() >= 1000);
        assertTrue(btc.h4.value.size() >= 200);
        assertEquals(50_000_000, btc.daily.value.get(0).quoteVolume, 0);
        assertEquals(100.5, btc.price.value, 0);
        assertEquals(101.2, btc.futuresPrice.value, 0);
        assertEquals("50", btc.futuresFilters.value.minNotional.toPlainString());
        assertEquals("0.01000000", btc.filters.value.stepSize.toPlainString());
        assertEquals(0.0001, btc.funding7d(NOW), 1e-15);
        assertEquals(NOW, btc.daily.fetchedAt);
        assertNotEquals(CoinCheck.Kind.NO_DATA, judge("BTCUSDT").mid.kind);
        assertNotEquals(CoinCheck.Kind.NO_DATA, judge("BTCUSDT").shortTerm.kind);
        assertEquals("山寨幣不做合約，不用抓", 0, fake.count("fapi.binance.com/fapi/v1/ticker/price?symbol=SOL"));
        assertNull(store.load("SOLUSDT").h4.value);
        assertEquals(Refresher.Outcome.DONE, store.lastRun().outcome);
        assertEquals(NOW, store.lastRun().doneAt);
        assertEquals(8, store.candidates().size());
    }

    @Test
    public void repeatedRefreshIsCheap() {
        refresh("BTCUSDT", "SOLUSDT");
        at(NOW + 10_000);
        refresh("BTCUSDT", "SOLUSDT");
        assertEquals(List.of(Binance.SPOT + "/api/v3/time"), fake.urls);
        at(NOW + 5 * MIN);
        refresh("BTCUSDT", "SOLUSDT");
        assertEquals("時間、現價、合約現價", 3, fake.urls.size());
        at(NOW + 4 * HOUR);
        refresh("BTCUSDT", "SOLUSDT");
        assertEquals(1, fake.count("interval=4h"));
        assertEquals(0, fake.count("interval=1d"));
        assertEquals(0, fake.count("fundingRate"));
        at(NOW + 8 * HOUR);
        refresh("BTCUSDT", "SOLUSDT");
        assertEquals(1, fake.count("fundingRate"));
        assertEquals(0, fake.count("exchangeInfo"));
        at(NOW + DAY);
        refresh("BTCUSDT", "SOLUSDT");
        assertEquals("每個幣兩頁", 4, fake.count("interval=1d"));
        assertEquals(1, fake.count("fapi/v1/exchangeInfo"));
        assertEquals(1, fake.count("events.json"));
    }

    @Test
    public void oneCoinFailingLeavesTheOthersAlone() {
        fake.override.put("klines?symbol=ETHUSDT&interval=1d", new Http.Response(500, ""));
        fake.override.put("klines?symbol=SOLUSDT", null);
        fake.override.put("klines?symbol=BNBUSDT", new Http.Response(200, "[[1]]"));
        Refresher.Result r = refresh("ETHUSDT", "SOLUSDT", "BNBUSDT", "XRPUSDT");
        assertEquals(Refresher.Outcome.DONE, r.outcome);
        assertEquals(List.of("ETHUSDT", "SOLUSDT", "BNBUSDT"), r.failed);
        assertEquals(ErrorKind.SERVER, store.load("ETHUSDT").daily.error);
        assertNotNull(store.load("ETHUSDT").h4.value);
        assertEquals(ErrorKind.OFFLINE, store.load("SOLUSDT").daily.error);
        assertEquals(ErrorKind.MALFORMED, store.load("BNBUSDT").daily.error);
        assertNull(store.load("XRPUSDT").daily.error);
        noSignal(judge("SOLUSDT"));
        assertNotEquals(CoinCheck.Kind.NO_DATA, judge("XRPUSDT").mid.kind);
    }

    @Test
    public void failureKeepsOldDataWithItsOldTime() {
        refresh("SOLUSDT");
        at(NOW + DAY);
        fake.override.put("klines", null);
        refresh("SOLUSDT");
        CoinData d = store.load("SOLUSDT");
        assertEquals(NOW, d.daily.fetchedAt);
        assertEquals(ErrorKind.OFFLINE, d.daily.error);
        assertEquals(NOW + DAY, d.daily.errorAt);
        assertTrue("練習還能用", d.daily.value.size() >= 1000);
        assertEquals(Bars.Problem.STALE, judge("SOLUSDT").mid.problem);
        fake.override.clear();
        refresh("SOLUSDT");
        assertNull(store.load("SOLUSDT").daily.error);
        assertNotEquals(CoinCheck.Kind.NO_DATA, judge("SOLUSDT").mid.kind);
    }

    @Test
    public void emptyAnswerDoesNotWipeHistory() {
        refresh("SOLUSDT");
        at(NOW + DAY);
        fake.override.put("klines", new Http.Response(200, "[]"));
        refresh("SOLUSDT");
        assertEquals(ErrorKind.MALFORMED, store.load("SOLUSDT").daily.error);
        assertTrue(store.load("SOLUSDT").daily.value.size() >= 1000);
    }

    @Test
    public void haltedAndDelistedCoinsGiveNoSignalEvenWithFreshBars() {
        refresh("SOLUSDT", "SUIUSDT");
        at(NOW + HOUR);
        fake.prices.remove("SOLUSDT");
        fake.statuses.put("SOLUSDT", "BREAK");
        fake.prices.remove("SUIUSDT");
        fake.override.put("exchangeInfo?symbol=SUIUSDT", new Http.Response(400, "{\"code\":-1121,\"msg\":\"Invalid symbol.\"}"));
        refresh("SOLUSDT", "SUIUSDT");
        CoinData sol = store.load("SOLUSDT");
        assertEquals(CoinData.Block.NOT_TRADING, sol.block(phone.now));
        assertEquals("BREAK", sol.status.value);
        assertEquals(CoinData.Block.NOT_LISTED, store.load("SUIUSDT").block(phone.now));
        noSignal(judge("SOLUSDT"));
        noSignal(judge("SUIUSDT"));
        assertTrue(sol.daily.value.size() >= 1000);
        // 恢復交易就恢復判斷
        fake.prices.put("SOLUSDT", "100.5");
        at(NOW + 2 * HOUR);
        refresh("SOLUSDT", "SUIUSDT");
        assertNotEquals(CoinCheck.Kind.NO_DATA, judge("SOLUSDT").mid.kind);
    }

    @Test
    public void unconfirmedStatusGivesNoSignal() {
        refresh("SOLUSDT");
        at(NOW + DAY);
        fake.override.put("ticker/price?symbolStatus", null);
        fake.override.put("api/v3/exchangeInfo", null);
        refresh("SOLUSDT");
        CoinData d = store.load("SOLUSDT");
        assertNull("K 棒抓到了", d.daily.error);
        assertEquals(CoinData.Block.STATUS_UNCONFIRMED, d.block(phone.now));
        noSignal(judge("SOLUSDT"));
        assertEquals(CoinData.Block.NEVER_LOADED, store.load("XRPUSDT").block(NOW));
        fake.override.remove("api/v3/exchangeInfo");
        refresh("SOLUSDT");
        assertEquals("單獨查得到就算確認過", CoinData.Block.NONE, store.load("SOLUSDT").block(phone.now));
    }

    @Test
    public void shortHistorySaysHowManyDaysAreMissing() {
        fake.history.put("SUIUSDT", 150);
        refresh("SUIUSDT");
        assertEquals(50, judge("SUIUSDT").mid.barsMissing);
    }

    @Test
    public void gapInBarsIsStoredButGivesNoSignal() {
        refresh("SOLUSDT");
        org.json.JSONArray a = new org.json.JSONArray();
        long today = NOW - 2 * MIN;
        for (int i = 300; i >= 0; i--) if (i != 40) a.put(FakeBinance.kline(today - i * DAY, DAY, 100, "1"));
        at(NOW + 1);
        kv.map.remove("data.daily.SOLUSDT");
        fake.override.put("klines", new Http.Response(200, a.toString()));
        refresh("SOLUSDT");
        assertEquals(Bars.Problem.GAP, judge("SOLUSDT").mid.problem);
    }

    @Test
    public void regionBlockAsksOnlyOnceAndSpotStillWorks() {
        fake.override.put("fapi.binance.com", new Http.Response(451, "{}"));
        Refresher.Result r = refresh("BTCUSDT", "ETHUSDT");
        assertEquals(Refresher.Outcome.DONE, r.outcome);
        assertEquals(1, fake.count("fapi.binance.com"));
        CoinData eth = store.load("ETHUSDT");
        assertEquals(ErrorKind.REGION_BLOCKED, eth.funding.error);
        assertEquals(ErrorKind.REGION_BLOCKED, eth.futuresPrice.error);
        assertEquals(ErrorKind.REGION_BLOCKED, eth.futuresFilters.error);
        assertNull(eth.funding7d(NOW));
        assertNull(eth.futuresPrice.value);
        assertNotEquals(CoinCheck.Kind.NO_DATA, judge("ETHUSDT").mid.kind);
    }

    @Test
    public void rateLimitStopsAtOnceAndWaits() {
        fake.override.put("klines?symbol=ETHUSDT", new Http.Response(429, ""));
        Refresher.Result r = refresh("SOLUSDT", "ETHUSDT", "XRPUSDT");
        assertEquals(Refresher.Outcome.RATE_LIMITED, r.outcome);
        assertEquals(0, fake.count("klines?symbol=XRPUSDT"));
        assertNotNull("已完成的留著", store.load("SOLUSDT").daily.value);
        assertEquals(ErrorKind.RATE_LIMITED, store.load("ETHUSDT").daily.error);
        fake.override.clear();
        phone.now += MIN;
        assertEquals(Refresher.Outcome.RATE_LIMITED, refresh("XRPUSDT").outcome);
        assertTrue("等待期間一個請求都不送", fake.urls.isEmpty());
        phone.now += MIN;
        assertEquals(Refresher.Outcome.DONE, refresh("XRPUSDT").outcome);
        fake.override.put("api/v3/time", new Http.Response(418, ""));
        assertEquals(Refresher.Outcome.RATE_LIMITED, refresh("XRPUSDT").outcome);
        assertEquals(1, fake.urls.size());
        phone.now += 9 * MIN;
        assertTrue(store.limited());
        phone.now -= DAY;
        assertFalse("時鐘往回調，不能等一整天", store.limited());
    }

    @Test
    public void offlineFailsFast() {
        refresh("SOLUSDT");
        fake.override.put("https", null);
        Refresher.Result r = refresh("SOLUSDT", "XRPUSDT");
        assertEquals(Refresher.Outcome.FAILED, r.outcome);
        assertEquals(ErrorKind.OFFLINE, r.error);
        assertEquals(2, fake.urls.size());
        assertEquals(Refresher.Outcome.FAILED, store.lastRun().outcome);
        assertEquals(ErrorKind.OFFLINE, store.lastRun().error);
        assertEquals(NOW, store.lastRun().doneAt);
        assertNotNull(store.load("SOLUSDT").daily.value);
    }

    @Test
    public void deadlineStopsAndKeepsWhatIsDone() {
        fake.hook = url -> phone.now = server.now += MIN;
        // 時間、現價、SOL 兩頁：到第四個請求後剛好用完
        fake.urls.clear();
        Refresher.Result r = refresher.refresh(List.of("SOLUSDT", "XRPUSDT"), NOW + 4 * MIN, new CoinStore.Run());
        assertEquals(Refresher.Outcome.DEADLINE, r.outcome);
        assertNotNull(store.load("SOLUSDT").daily.value);
        assertNull(store.load("XRPUSDT").daily.value);
        assertEquals(4, fake.urls.size());
    }

    @Test
    public void cancelledRunWritesNothingMore() {
        CoinStore.Run run = new CoinStore.Run();
        fake.hook = url -> {
            if (url.contains("klines?symbol=XRPUSDT")) run.cancel();
        };
        Refresher.Result r = refresher.refresh(List.of("SOLUSDT", "XRPUSDT"), NOW + HOUR, run);
        assertEquals(Refresher.Outcome.CANCELLED, r.outcome);
        assertNotNull(store.load("SOLUSDT").daily.value);
        assertNull(store.load("XRPUSDT").daily.value);
        assertNull(store.lastRun().outcome);
        fake.urls.clear();
        refresher.refresh(List.of("SOLUSDT"), NOW + HOUR, run);
        assertTrue(fake.urls.isEmpty());
    }

    @Test
    public void olderRefreshCannotOverwriteNewerOne() {
        // 第一輪等現價的時候，第二輪整個跑完；之後第一輪才拿到舊價格
        boolean[] nested = {false};
        fake.hook = url -> {
            if (!url.contains("ticker/price?symbolStatus") || nested[0]) return;
            nested[0] = true;
            fake.prices.put("SOLUSDT", "200");
            refresher.refresh(List.of("SOLUSDT"), NOW + HOUR, new CoinStore.Run());
            fake.prices.put("SOLUSDT", "100");
        };
        refresher.refresh(List.of("SOLUSDT"), NOW + HOUR, new CoinStore.Run());
        assertEquals(200, store.load("SOLUSDT").price.value, 0);
    }

    @Test
    public void partKeepsNewerValueButOlderSuccessCanFillAGap() {
        Part<Double> p = Part.<Double>none().failed(ErrorKind.OFFLINE, 20, 2).ok(1.0, 10, 1);
        assertEquals(1.0, p.value, 0);
        assertEquals("較新的那次失敗要留著", ErrorKind.OFFLINE, p.error);
        assertEquals(2.0, p.ok(2.0, 30, 3).failed(ErrorKind.SERVER, 5, 2).value, 0);
        assertNull(p.ok(2.0, 30, 3).failed(ErrorKind.SERVER, 5, 2).error);
    }

    @Test
    public void wrongPhoneClockUsesServerTime() {
        // 幣安還沒到 00:00，手機快了 10 分鐘：今天的日線不能當成已收盤
        server.now = NOW - 5 * MIN;
        phone.now = NOW + 5 * MIN;
        refresh("SOLUSDT");
        assertEquals(-10 * MIN, store.clockOffset());
        assertEquals(server.now, store.now());
        List<Candle> d = store.load("SOLUSDT").daily.value;
        assertTrue(d.get(d.size() - 1).bar.closeTime < server.now);
        assertNotEquals(CoinCheck.Kind.NO_DATA, judge("SOLUSDT").mid.kind);
    }

    @Test
    public void smallSkewNeverStoresAnOpenBar() {
        server.now = NOW - 2 * MIN - 20_000; // 23:59:40
        phone.now = NOW - 2 * MIN + 20_000; // 00:00:20
        refresh("SOLUSDT");
        assertEquals("一分鐘內用手機時間", 0, store.clockOffset());
        List<Candle> d = store.load("SOLUSDT").daily.value;
        assertTrue(d.get(d.size() - 1).bar.closeTime < server.now);
        noSignal(judge("SOLUSDT"));
    }

    @Test
    public void clockSetBackDoesNotReviveAnOldSignal() {
        refresh("SOLUSDT");
        phone.now -= 3 * DAY;
        assertEquals(NOW, store.now());
    }

    @Test
    public void corruptedCacheIsJustRefetched() {
        refresh("BTCUSDT");
        for (String key : List.copyOf(kv.map.keySet())) kv.map.put(key, "{壞掉");
        assertEquals(CoinData.Block.NEVER_LOADED, store.load("BTCUSDT").block(NOW));
        assertTrue(store.candidates().isEmpty());
        assertEquals(Refresher.Outcome.DONE, refresh("BTCUSDT").outcome);
        assertNotEquals(CoinCheck.Kind.NO_DATA, judge("BTCUSDT").mid.kind);
        store.forget("BTCUSDT");
        assertNull(store.load("BTCUSDT").daily.value);
        assertTrue(kv.map.keySet().stream().noneMatch(k -> k.contains("BTCUSDT") && !k.contains("candidates")));
    }

    @Test
    public void snapshotFollowsListOrderAndCarriesTheCalendar() {
        at(Instant.parse("2027-01-08T00:01:00Z").toEpochMilli());
        refresh("SOLUSDT", "BTCUSDT");
        Snapshot s = Snapshot.load(store, calendar, List.of("SOLUSDT", "BTCUSDT"));
        assertEquals("SOLUSDT", s.coins.get(0).symbol);
        assertEquals(Boolean.TRUE, s.eventWithin24h);
        assertEquals(Calendar.Type.NFP, s.nextEvent.type);
        assertEquals(Boolean.TRUE, s.input(s.coins.get(1)).eventWithin24h);
        assertEquals(RuleConfig.FUNDING_COUNT, s.coins.get(1).funding.value.size());
    }
}
