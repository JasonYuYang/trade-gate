package tw.tradegate.core.board;

import static org.junit.Assert.*;

import org.json.JSONArray;
import org.junit.Before;
import org.junit.Test;

import java.math.BigDecimal;
import tw.tradegate.core.ledger.Amounts;
import tw.tradegate.core.ledger.Hedge;
import tw.tradegate.core.ledger.HedgeRequest;
import tw.tradegate.core.ledger.Ledger;
import tw.tradegate.core.ledger.OpenRequest;
import tw.tradegate.core.Fakes;
import tw.tradegate.core.Holding;
import tw.tradegate.core.Http;
import tw.tradegate.core.Settings;
import tw.tradegate.core.data.CalendarStore;
import tw.tradegate.core.data.CoinStore;
import tw.tradegate.core.data.FakeBinance;
import tw.tradegate.core.data.Refresher;
import tw.tradegate.core.data.Snapshot;
import tw.tradegate.rules.Allocator;
import tw.tradegate.rules.Direction;
import tw.tradegate.rules.DrawdownLines;
import tw.tradegate.rules.Market;
import tw.tradegate.rules.Strategy;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

public class BoardTest {
    static final long NOW = Instant.parse("2026-12-30T00:02:00Z").toEpochMilli();
    static final long DAY = FakeBinance.DAY;
    /** 最後一根已收盤日線的開盤時間。 */
    static final long LAST = Math.floorDiv(NOW, DAY) * DAY - DAY;

    final Fakes.FakeClock clock = new Fakes.FakeClock();
    final Fakes.MemoryKv kv = new Fakes.MemoryKv();
    final FakeBinance fake = new FakeBinance(clock);
    final Settings settings = new Settings(kv);
    /** 緩漲或緩跌、最後一天突破的幣。 */
    final Set<String> up = new TreeSet<>(), down = new TreeSet<>();

    boolean freshH4;
    /** 這個時間開盤的 K 棒（4 小時或日線）最高衝到 spike，收盤不變。 */
    long spikeAt;
    String spikeBar = "4h";
    double spike;

    @Before
    public void setUp() {
        clock.now = NOW;
        settings.setEquity(10_000.0);
    }

    /** 每天 0.1% 的趨勢，最後一天再多走 3%。 */
    static double close(long open, int sign) {
        return 100 * Math.pow(1.001, sign * (open - LAST) / (double) DAY) * (open >= LAST ? 1 + sign * 0.03 : 1);
    }

    Http market() {
        return url -> {
            Http.Response r = fake.get(url);
            if (r.code != 200 || !url.contains("/klines")) return r;
            String symbol = url.replaceAll(".*symbol=([A-Z]+).*", "$1");
            if (spike > 0 && url.contains("interval=" + spikeBar)) {
                JSONArray b = new JSONArray(r.body);
                for (int i = 0; i < b.length(); i++) if (b.getJSONArray(i).getLong(0) == spikeAt) b.getJSONArray(i).put(2, String.valueOf(spike));
                r = new Http.Response(200, b.toString());
            }
            int sign = up.contains(symbol) ? 1 : down.contains(symbol) ? -1 : 0;
            if (sign == 0) return r;
            JSONArray a = new JSONArray(r.body);
            for (int i = 0; i < a.length(); i++) {
                JSONArray k = a.getJSONArray(i);
                double c = close(k.getLong(0), sign);
                // 最後一根已收盤的 4 小時線再多走一點，才有短期突破
                if (freshH4 && url.contains("interval=4h") && i == a.length() - 2) c *= 1 + sign * 0.008;
                k.put(1, String.valueOf(c)).put(2, String.valueOf(c * 1.001)).put(3, String.valueOf(c * 0.999))
                        .put(4, String.valueOf(c));
            }
            return new Http.Response(200, a.toString());
        };
    }

    Board board(Board.Book book, String... symbols) {
        CoinStore store = new CoinStore(kv, clock);
        CalendarStore cal = new CalendarStore(kv);
        new Refresher(store, cal, market(), clock).refresh(List.of(symbols), clock.now + 300_000, new CoinStore.Run());
        return Board.build(Snapshot.load(store, cal, List.of(symbols)), settings, book);
    }

    Board board(String... symbols) {
        return board(Board.Book.none(settings.equity()), symbols);
    }

    void price(double p, String... symbols) {
        for (String s : symbols) fake.prices.put(s, String.valueOf(p));
    }

    static Holding holding(String symbol, Direction d, double stop, long at) {
        return new Holding("id", symbol, Strategy.MID, d == Direction.LONG ? Market.SPOT : Market.FUTURES, d,
                100, 1, stop, 0.005, 100, at, at);
    }

    static Board.Book book(Holding... hs) {
        Allocator.Account a = new Allocator.Account();
        a.equity = 10_000.0;
        for (Holding h : hs) {
            a.openRisk += h.risk;
            a.cashUsed += h.cashUsed;
            a.heldSymbols.add(h.symbol);
        }
        return new Board.Book(List.of(hs), a, DrawdownLines.Level.NORMAL, DrawdownLines.Level.NORMAL,
                DrawdownLines.Level.NORMAL);
    }

    static List<String> symbols(List<Board.Row> rows) {
        return rows.stream().map(Board.Row::symbol).collect(Collectors.toList());
    }

    @Test
    public void spotSignalGetsASize() {
        up.add("SOLUSDT");
        price(103, "SOLUSDT");
        Board b = board("SOLUSDT", "XRPUSDT");
        Plan p = b.rows.get(0).mid;
        assertEquals(Plan.Verdict.OPEN, p.verdict);
        assertEquals(Market.SPOT, p.signal.market);
        assertEquals(1, p.slot.size.leverage);
        assertTrue(p.slot.size.lossAtStop <= 10_000 * 0.005);
        assertEquals(Plan.Verdict.NO_OPEN, b.rows.get(1).mid.verdict);
        assertEquals(Plan.Verdict.NOT_APPLICABLE, b.rows.get(1).shortTerm.verdict);
        assertEquals(1, b.openCount());
        assertEquals(Board.Freshness.FRESH, b.freshness);
        assertEquals(NOW, b.dataAt);
    }

    @Test
    public void quotaFollowsWatchlistOrder() {
        String[] all = {"SOLUSDT", "BNBUSDT", "SUIUSDT", "XRPUSDT", "DOGEUSDT"};
        for (String s : all) up.add(s);
        price(103, all);
        settings.setEquity(100_000.0); // 現金夠，單看風險額度：每筆 0.5% 最多 4 筆
        settings.setRisk(0.005);
        Board b = board(all);
        List<String> blocked = new ArrayList<>();
        for (Board.Row r : b.rows) if (!r.mid.canOpen()) blocked.add(r.symbol() + r.mid.slot.outcome);
        assertEquals(List.of("DOGEUSDTQUOTA_FULL"), blocked);
        assertEquals(Plan.Verdict.NO_OPEN, b.rows.get(4).mid.verdict);
    }

    @Test
    public void chasingIsRefusedAndMissingEquityIsNot() {
        up.add("SOLUSDT");
        price(110, "SOLUSDT");
        assertEquals(Plan.Verdict.NO_OPEN, board("SOLUSDT").rows.get(0).mid.verdict);
        assertFalse(board("SOLUSDT").rows.get(0).mid.blocks.isEmpty());
        // 沒填總資金：訊號照樣判斷，只是沒有倉位
        clock.now += 60_000 * 30;
        price(103, "SOLUSDT");
        settings.setEquity(null);
        Plan p = board("SOLUSDT").rows.get(0).mid;
        assertEquals(Plan.Verdict.OPEN, p.verdict);
        assertNull(p.slot.size);
    }

    /** 合約價格讀不到：訊號照樣顯示，不拿現貨價代替。 */
    @Test
    public void missingFuturesPriceIsUnknown() {
        down.add("BTCUSDT");
        price(97, "BTCUSDT");
        fake.override.put("fapi.binance.com", new Http.Response(451, "{}"));
        Plan p = board("BTCUSDT").rows.get(0).mid;
        assertEquals(Direction.SHORT, p.signal.direction);
        assertEquals(Plan.Verdict.UNKNOWN, p.verdict);
        assertTrue(p.priceMissing);
        assertNull(p.price);
    }

    @Test
    public void altcoinShortIsRefused() {
        down.add("SOLUSDT");
        Plan p = board("SOLUSDT").rows.get(0).mid;
        assertEquals(Plan.Verdict.NO_OPEN, p.verdict);
        assertEquals(tw.tradegate.rules.CoinCheck.Kind.ALT_NO_SHORT, p.signal.kind);
    }

    @Test
    public void heldCoinIsNotOpenedAgainAndComesFirst() {
        up.add("SOLUSDT");
        up.add("BNBUSDT");
        price(103, "SOLUSDT", "BNBUSDT");
        Board b = board(book(holding("SOLUSDT", Direction.LONG, 90, NOW - 10 * DAY)), "XRPUSDT", "BNBUSDT", "SOLUSDT");
        assertEquals(List.of("SOLUSDT", "BNBUSDT", "XRPUSDT"), symbols(b.byUrgency()));
        assertEquals(List.of("XRPUSDT", "BNBUSDT", "SOLUSDT"), symbols(b.rows));
        assertEquals(Allocator.Outcome.ALREADY_HELD, b.rows.get(2).mid.slot.outcome);
        assertEquals(1, b.holdingCount);
        assertEquals(0.005, b.openRisk, 0);
        assertEquals(1, b.openCount());
        assertTrue(b.byUrgency().get(0).needsAction());
    }

    /** 中期和短期同一天都有訊號：短期不開，但不能說成「已有持倉」。 */
    @Test
    public void shortTermYieldsToMidWithoutClaimingAHolding() {
        down.add("BTCUSDT");
        freshH4 = true;
        fake.override.put("/fapi/v1/ticker/price", new Http.Response(200, "{\"symbol\":\"BTCUSDT\",\"price\":\"96.6\"}"));
        Board.Row r = board("BTCUSDT").rows.get(0);
        assertEquals(Allocator.Outcome.OPEN, r.mid.slot.outcome);
        assertEquals(Allocator.Outcome.ALREADY_HELD, r.shortTerm.slot.outcome);
        assertFalse(r.held());
        assertTrue(Words.reasons(r, r.shortTerm).contains("中期已有訊號，同一個幣不開第二筆"));
    }

    StopAdvice advice(Holding h) {
        return board(book(h), h.symbol).rows.get(0).stops.get(0);
    }

    /** 長期到停手線就不能再叫人買；目標變 0 還有持倉，要說賣出。 */
    @Test
    public void longTermLineRespectsTheStopLineAndSaysSell() {
        up.add("BTCUSDT");
        assertEquals("長期（現貨）：BTC 低於目標，可以買", Words.longTermToday(board(book(), "BTCUSDT")));
        Board.Book halted = new Board.Book(List.of(), book().account, DrawdownLines.Level.NORMAL,
                DrawdownLines.Level.NORMAL, DrawdownLines.Level.STOP);
        assertNull(Words.longTermToday(board(halted, "BTCUSDT")));
        assertNull("帳本讀不到，不知道已經有多少", Words.longTermToday(board(Board.Book.unreadable(10_000.0), "BTCUSDT")));

        down.add("ETHUSDT");
        Holding lt = new Holding("x", "ETHUSDT", Strategy.LONG_TERM, Market.SPOT, Direction.LONG, 100, 10,
                Double.NaN, 0, 1000, NOW - DAY, NOW - DAY);
        assertEquals("長期（現貨）：ETH 要賣出", Words.longTermToday(board(book(lt), "ETHUSDT")));
        assertNull(Words.longTermToday(board(book(), "ETHUSDT")));
    }

    private static Holding lot(String symbol, double qty, boolean own) {
        return new Holding(symbol + qty, symbol, Strategy.LONG_TERM, Market.SPOT, Direction.LONG, 100, qty,
                Double.NaN, 0, 100 * qty, NOW - DAY, NOW - DAY, own ? tw.tradegate.core.Keep.OWN : tw.tradegate.core.Keep.RULE);
    }

    /** 自己長抱的不叫人賣、也不叫人再買；混著的只賣照規則的那部分，占比仍然全部算。 */
    @Test
    public void ownHoldingIsLeftAlone() {
        down.add("ETHUSDT");
        Board b = board(book(lot("ETHUSDT", 10, true)), "ETHUSDT");
        assertNull(Words.longTermToday(b));
        assertEquals(tw.tradegate.rules.LongTerm.Advice.HOLD, b.rows.get(0).longAdvice);
        assertTrue(b.rows.get(0).onlyOwn());
        assertEquals(Words.OWN, Words.stop(b.rows.get(0).stops.get(0)));
        b = board(book(lot("ETHUSDT", 10, true), lot("ETHUSDT", 5, false)), "ETHUSDT");
        assertEquals("長期（現貨）：ETH（自己長抱的除外） 要賣出", Words.longTermToday(b));
        assertTrue(b.rows.get(0).mixed() && !b.rows.get(0).onlyOwn());
        assertEquals(b.rows.get(0).longShare * 2 / 3, b.rows.get(0).ownShare, 1e-12);

        up.add("BTCUSDT");
        assertEquals("長期（現貨）：BTC 低於目標，可以買", Words.longTermToday(board(book(lot("BTCUSDT", 1, false)), "BTCUSDT")));
        assertNull("不照規則，也不叫他補", Words.longTermToday(board(book(lot("BTCUSDT", 1, true)), "BTCUSDT")));
        assertNull("自己長抱的已經很多，不再叫人買", Words.longTermToday(board(book(lot("BTCUSDT", 90, true), lot("BTCUSDT", 1, false)), "BTCUSDT")));
    }

    /** 選「可以買時提醒」：不叫他賣，低於目標時要說可以買；已經夠多就不說。 */
    @Test
    public void ownHoldingCanStillAskWhenToBuy() {
        down.add("ETHUSDT");
        up.add("BTCUSDT");
        assertNull(Words.longTermToday(board(book(ask("ETHUSDT", 1)), "ETHUSDT")));
        Board b = board(book(ask("BTCUSDT", 1), lot("BTCUSDT", 2, true)), "BTCUSDT");
        assertEquals("長期（現貨）：BTC 低於目標，可以買", Words.longTermToday(b));
        assertTrue(b.rows.get(0).onlyOwn() && !b.rows.get(0).offRule());
        b = board(book(ask("BTCUSDT", 90)), "BTCUSDT");
        assertEquals(tw.tradegate.rules.LongTerm.Advice.HOLD, b.rows.get(0).longAdvice);
    }

    private static Holding ask(String symbol, double qty) {
        return new Holding(symbol + qty, symbol, Strategy.LONG_TERM, Market.SPOT, Direction.LONG, 100, qty,
                Double.NaN, 0, 100 * qty, NOW - DAY, NOW - DAY, tw.tradegate.core.Keep.OWN_BUY);
    }

    /** 賣掉照規則的之後，剩下的夠抵避險、也夠押，就不必先平避險。 */
    @Test
    public void hedgeIsClosedFirstOnlyWhenTheRestCannotCoverIt() {
        down.add("ETHUSDT");
        assertEquals("長期（現貨）：ETH（自己長抱的除外） 要賣出", mixedHedge(Hedge.Kind.USDT, "5", "300", 5));
        assertEquals("長期（現貨）：ETH（先平掉 1 顆 USDT 本位避險；自己長抱的除外） 要賣出", mixedHedge(Hedge.Kind.USDT, "5", "300", 4));
        assertEquals("長期（現貨）：ETH（自己長抱的除外） 要賣出", mixedHedge(Hedge.Kind.COIN, "10", "3", 3));
        assertEquals("空單只有 1 顆，但押了 4 顆、只剩 3 顆：平四分之一，進位成整張", "長期（現貨）：ETH（先平掉 3 張幣本位避險（約 0.3 顆）；自己長抱的除外） 要賣出", mixedHedge(Hedge.Kind.COIN, "10", "4", 3));
        assertEquals("長期（現貨）：ETH（先平避險空單） 要賣出", mixedHedge(Hedge.Kind.USDT, "5", "300", 0));
    }

    private String mixedHedge(Hedge.Kind kind, String size, String margin, double own) {
        Ledger l = new Ledger(new tw.tradegate.core.Fakes.MemoryKv(), () -> NOW);
        HedgeRequest h = new HedgeRequest();
        h.symbol = "ETHUSDT";
        h.kind = kind;
        h.entry = new BigDecimal("100");
        h.size = new BigDecimal(size);
        h.margin = new BigDecimal(margin);
        h.openedAt = NOW - DAY;
        l.openHedge(h);
        Board.Book b = own == 0 ? book(lot("ETHUSDT", 9, false)) : book(lot("ETHUSDT", own, true), lot("ETHUSDT", 9, false));
        return Words.longTermToday(board(new Board.Book(b.holdings, b.account, DrawdownLines.Level.NORMAL, DrawdownLines.Level.NORMAL,
                DrawdownLines.Level.NORMAL, l.exposures()), "ETHUSDT"));
    }

    /** 避險空單三種要處理的情況，各自都要跳出來；沒事的時候不吵。 */
    @Test
    public void hedgeTroubleIsRaisedForEachReason() {
        Ledger l = new Ledger(new tw.tradegate.core.Fakes.MemoryKv(), () -> NOW);
        OpenRequest q = new OpenRequest();
        q.symbol = "BTCUSDT";
        q.strategy = Strategy.LONG_TERM;
        q.direction = Direction.LONG;
        q.entry = new BigDecimal("100");
        q.qty = new BigDecimal("10");
        q.equity = new BigDecimal("10000");
        q.openedAt = NOW - DAY;
        l.open(q);
        double price = board(book(), "BTCUSDT").rows.get(0).coin.price.value;
        assertEquals("避險空單 5 顆", trouble(l, price, "5", 2, null, false));
        assertEquals("避險空單可能已被強平，請到交易所確認", trouble(l, price * 0.8, "5", 0.1, null, true));
        assertEquals("已漲到你設的價，照計畫該收掉避險空單", trouble(l, price * 0.9, "5", 2, price * 0.95, true));
        assertEquals("避險空單比現貨多 5 顆，多的不是避險", trouble(l, price, "15", 2, null, true));
    }

    /** 價格半夜衝過強平價又掉回來：交易所已經平掉了，不能還說避險在。 */
    @Test
    public void spikeThroughTheHedgeIsNotForgotten() {
        long h4 = 4 * 3_600_000L;
        double price = board(book(), "BTCUSDT").rows.get(0).coin.price.value;
        Ledger l = new Ledger(new tw.tradegate.core.Fakes.MemoryKv(), () -> NOW);
        HedgeRequest q = new HedgeRequest();
        q.symbol = "BTCUSDT";
        q.kind = Hedge.Kind.USDT;
        q.entry = Amounts.parse(Amounts.plain(price));
        q.size = BigDecimal.ONE;
        q.margin = Amounts.parse(Amounts.plain(price * 0.2)); // 約漲 19.4% 強平
        q.closeAbove = Amounts.parse(Amounts.plain(price * 1.1));
        q.openedAt = NOW - 2 * DAY;
        Hedge h = l.openHedge(q);
        lotOf(l, price);
        assertEquals("避險空單 1 顆", spiked(l, 0, 0, false));
        assertEquals("避險空單 1 顆", spiked(l, NOW - 2 * DAY - 120_000 - h4, price * 1.3, false)); // 開倉之前的不算
        long last = Math.floorDiv(NOW, h4) * h4 - h4;
        assertEquals("價格碰過你設的收掉價，請確認避險要不要收", spiked(l, last, price * 1.12, true));
        assertEquals("價格碰過估算的強平價，請到交易所確認避險還在不在", spiked(l, last, price * 1.25, true));
        // 去交易所看過、還在，存一次修改就不再提醒；匯出再讀回來也一樣
        Ledger.HedgeEdit e = new Ledger.HedgeEdit();
        e.closeAbove = q.closeAbove;
        l.editHedge(h.id, e);
        assertEquals("沒說看到哪裡，就不能當成確認過", "價格碰過估算的強平價，請到交易所確認避險還在不在", spiked(l, last, price * 1.25, true));
        e.seenUntil = last; // 存的時候這根還沒收盤，使用者沒看過
        l.editHedge(h.id, e);
        assertEquals("價格碰過估算的強平價，請到交易所確認避險還在不在", spiked(l, last, price * 1.25, true));
        e.seenUntil = board(book(), "BTCUSDT").rows.get(0).hedgeSeenUntil();
        assertEquals(last + h4, e.seenUntil);
        l.editHedge(h.id, e);
        Ledger other = new Ledger(new tw.tradegate.core.Fakes.MemoryKv(), () -> NOW);
        other.importJson(l.exportJson(null));
        assertEquals("避險空單 1 顆", spiked(l, last, price * 1.25, false));
        assertEquals("避險空單 1 顆", spiked(other, last, price * 1.25, false));
    }

    /** 比 4 小時線更早的，用日線看。 */
    @Test
    public void oldSpikeIsSeenInDailyBars() {
        double price = board(book(), "BTCUSDT").rows.get(0).coin.price.value;
        Ledger l = new Ledger(new tw.tradegate.core.Fakes.MemoryKv(), () -> NOW);
        HedgeRequest q = new HedgeRequest();
        q.symbol = "BTCUSDT";
        q.kind = Hedge.Kind.USDT;
        q.entry = Amounts.parse(Amounts.plain(price));
        q.size = BigDecimal.ONE;
        q.margin = Amounts.parse(Amounts.plain(price * 0.2));
        q.openedAt = NOW - 100 * DAY;
        l.openHedge(q);
        lotOf(l, price);
        spikeBar = "1d";
        assertEquals("價格碰過估算的強平價，請到交易所確認避險還在不在", spiked(l, LAST - 80 * DAY, price * 1.3, true));
    }

    /** 開倉那根 K 棒後半段衝上去也要看到。 */
    @Test
    public void spikeInTheOpeningBarIsSeen() {
        long h4 = 4 * 3_600_000L, last = Math.floorDiv(NOW, h4) * h4 - h4;
        double price = board(book(), "BTCUSDT").rows.get(0).coin.price.value;
        Ledger l = new Ledger(new tw.tradegate.core.Fakes.MemoryKv(), () -> NOW);
        lotOf(l, price);
        HedgeRequest q = new HedgeRequest();
        q.symbol = "BTCUSDT";
        q.kind = Hedge.Kind.USDT;
        q.entry = Amounts.parse(Amounts.plain(price));
        q.size = BigDecimal.ONE;
        q.margin = Amounts.parse(Amounts.plain(price * 0.2));
        q.openedAt = last + 3_600_000L;
        l.openHedge(q);
        assertEquals("價格碰過估算的強平價，請到交易所確認避險還在不在", spiked(l, last, price * 1.25, true));
    }

    private static void lotOf(Ledger l, double price) {
        OpenRequest q = new OpenRequest();
        q.symbol = "BTCUSDT";
        q.strategy = Strategy.LONG_TERM;
        q.direction = Direction.LONG;
        q.entry = Amounts.parse(Amounts.plain(price));
        q.qty = BigDecimal.ONE;
        q.equity = new BigDecimal("10000");
        q.openedAt = NOW - 100 * DAY;
        l.open(q);
    }

    private String spiked(Ledger l, long at, double high, boolean want) {
        spikeAt = at;
        spike = high;
        kv.map.clear();
        settings.setEquity(10_000.0);
        Board.Row r = board(new Board.Book(List.of(), book().account, DrawdownLines.Level.NORMAL, DrawdownLines.Level.NORMAL,
                DrawdownLines.Level.NORMAL, l.exposures()), "BTCUSDT").rows.get(0);
        assertEquals(want, r.hedgeTrouble());
        return Words.hedge(r);
    }

    /** 開一筆避險、看這一列怎麼說，再平掉。margin 是名目的幾倍。 */
    private String trouble(Ledger l, double entry, String size, double margin, Double above, boolean want) {
        HedgeRequest h = new HedgeRequest();
        h.symbol = "BTCUSDT";
        h.kind = Hedge.Kind.USDT;
        h.entry = Amounts.parse(Amounts.plain(entry));
        h.size = new BigDecimal(size);
        h.margin = Amounts.parse(Amounts.plain(entry * h.size.doubleValue() * margin));
        h.closeAbove = above == null ? null : Amounts.parse(Amounts.plain(above));
        h.openedAt = NOW - DAY;
        Hedge made = l.openHedge(h);
        Board.Book empty = book();
        Board.Row r = board(new Board.Book(List.of(), empty.account, DrawdownLines.Level.NORMAL, DrawdownLines.Level.NORMAL,
                DrawdownLines.Level.NORMAL, l.exposures()), "BTCUSDT").rows.get(0);
        l.closeHedge(made.id, null, h.entry, NOW, false);
        assertEquals(want, r.hedgeTrouble());
        assertEquals(want, r.needsAction());
        return Words.hedge(r);
    }

    /** 拿來比的是收盤，不是現價：兩個數字都要寫出來，否則現價還沒到時像算錯。 */
    @Test
    public void passedStopNamesTheCloseItWasComparedWith() {
        // 上漲途中的空單：通道中點在收盤下面，掛不出去
        up.add("BTCUSDT");
        t(Strategy.MID, "日線收盤 ");
        t(Strategy.SHORT, "4 小時收盤 ");
    }

    private void t(Strategy st, String head) {
        Holding h = new Holding("x", "BTCUSDT", st, Market.FUTURES, Direction.SHORT, 100, 1, 200, 0.005, 10,
                NOW - DAY / 2, NOW - DAY / 2);
        StopAdvice a = advice(h);
        assertEquals(StopAdvice.Action.EXIT_NOW, a.action);
        assertTrue(a.close > a.to);
        assertNotEquals(Words.price(a.close), Words.price(a.to));
        assertEquals(head + Words.price(a.close) + " 已越過新止損 " + Words.price(a.to) + "，直接出場", Words.stop(a));
    }

    /** 超過目標太多也是「要調整」，但不能說成可以買。 */
    @Test
    public void aboveTargetIsNotABuy() {
        up.add("BTCUSDT");
        Holding lots = new Holding("x", "BTCUSDT", Strategy.LONG_TERM, Market.SPOT, Direction.LONG, 100, 90,
                Double.NaN, 0, 9000, NOW - DAY, NOW - DAY);
        Board b = board(book(lots), "BTCUSDT");
        assertEquals(tw.tradegate.rules.LongTerm.Advice.ADJUST, b.rows.get(0).longAdvice);
        assertNull(Words.longTermToday(b));
    }

    @Test
    public void stopOnlyMovesInFavour() {
        up.add("SOLUSDT");
        StopAdvice move = advice(holding("SOLUSDT", Direction.LONG, 90, NOW - 10 * DAY));
        assertEquals(StopAdvice.Action.MOVE, move.action);
        // 通道中點：20 天前後收盤的最高（最後一天）與最低
        double mid = (close(LAST, 1) + close(LAST - 19 * DAY, 1)) / 2;
        assertEquals(mid, move.to, 1e-6);
        // 已經比今天算出來的高：不往下移
        StopAdvice keep = advice(holding("SOLUSDT", Direction.LONG, mid + 0.5, NOW - DAY / 2));
        assertEquals(StopAdvice.Action.KEEP, keep.action);
        assertEquals(mid + 0.5, keep.to, 0);
        // 照畫面取整後的價格掛單，不會每天叫你再移一次
        assertEquals(StopAdvice.Action.KEEP, advice(holding("SOLUSDT", Direction.LONG, mid - 0.005, NOW - DAY / 2)).action);
        // 進場後還沒有新的收盤
        assertEquals(StopAdvice.Action.KEEP, advice(holding("SOLUSDT", Direction.LONG, 90, NOW)).action);
    }

    @Test
    public void touchedOrPassedStop() {
        up.add("SOLUSDT");
        // 止損掛了十天，期間的最低價到過它
        assertEquals(StopAdvice.Action.MAYBE_HIT,
                advice(holding("SOLUSDT", Direction.LONG, close(LAST - 9 * DAY, 1), NOW - 10 * DAY)).action);
        // 盤整的幣：中點 103，收盤在下面就掛不出去
        double last = 100 + (LAST / DAY) % 7;
        StopAdvice flat = advice(holding("XRPUSDT", Direction.LONG, 90, NOW - DAY / 2));
        assertEquals(last <= 103 ? StopAdvice.Action.EXIT_NOW : StopAdvice.Action.MOVE, flat.action);
        assertEquals(103, flat.to, 1e-9);
        // 拿來比的是日線收盤，不是現價：要寫出是哪個數字，否則現價還沒到時像算錯
        if (last <= 103) assertEquals("日線收盤 " + Words.price(last) + " 已越過新止損 103，直接出場", Words.stop(flat));
        // 長期持有沒有止損
        Holding lt = new Holding("x", "BTCUSDT", Strategy.LONG_TERM, Market.SPOT, Direction.LONG, 100, 10,
                Double.NaN, 0, 1000, NOW - DAY, NOW - DAY);
        Board.Row r = board(book(lt), "BTCUSDT").rows.get(0);
        assertEquals(StopAdvice.Action.NONE, r.stops.get(0).action);
        assertEquals(10 * 100.5 / 10_000, r.longShare, 1e-12);
        assertNotNull(r.longAdvice);
    }

    /** 一個幣讀不到，其他幣照常；過期後不沿用舊訊號，持倉也不說「不用動」。 */
    @Test
    public void failuresStayLocalAndOldDataGivesNoSignal() {
        up.add("SOLUSDT");
        price(103, "SOLUSDT");
        fake.override.put("symbol=XRPUSDT", null);
        Board b = board("SOLUSDT", "XRPUSDT");
        assertEquals(Plan.Verdict.OPEN, b.rows.get(0).mid.verdict);
        assertEquals(Plan.Verdict.NO_DATA, b.rows.get(1).mid.verdict);
        assertEquals(Board.Freshness.STALE, b.freshness);

        fake.override.put("binance", null);
        clock.now += DAY;
        Board old = board(book(holding("SOLUSDT", Direction.LONG, 90, NOW - DAY)), "SOLUSDT");
        assertEquals(Plan.Verdict.NO_DATA, old.rows.get(0).mid.verdict);
        assertEquals(StopAdvice.Action.NO_DATA, old.rows.get(0).stops.get(0).action);
        assertEquals(Board.Freshness.STALE, old.freshness);
        assertTrue(old.lastRunFailed);
        assertEquals("資料時間是真的讀到的那次", NOW, old.dataAt);
    }

    @Test
    public void nothingLoadedYet() {
        fake.override.put("binance", null);
        Board b = board("SOLUSDT");
        assertEquals(Board.Freshness.EMPTY, b.freshness);
        assertEquals(0, b.dataAt);
    }

    /** 下架的幣不會讓整個畫面一直顯示「資料已舊」。 */
    @Test
    public void delistedCoinIsNotStale() {
        fake.statuses.put("XRPUSDT", "BREAK");
        Board b = board("SOLUSDT", "XRPUSDT");
        assertEquals(Board.Freshness.FRESH, b.freshness);
        assertEquals(Plan.Verdict.NO_DATA, b.rows.get(1).mid.verdict);
    }

    @Test
    public void stopLineBlocksEverything() {
        up.add("SOLUSDT");
        price(103, "SOLUSDT");
        Board.Book b = new Board.Book(List.of(), book().account, DrawdownLines.Level.STOP, DrawdownLines.Level.NORMAL,
                DrawdownLines.Level.NORMAL);
        assertEquals(Plan.Verdict.NO_OPEN, board(b, "SOLUSDT").rows.get(0).mid.verdict);
    }

    @Test
    public void settingsSurviveAndIgnoreGarbage() {
        settings.setRisk(0.003);
        assertEquals(0.003, new Settings(kv).risk(), 0);
        kv.put("set.risk", "abc");
        kv.put("set.equity", "NaN");
        assertEquals(0.005, new Settings(kv).risk(), 0);
        assertNull(new Settings(kv).equity());
    }

    /** 帳本讀不到時，本來可開的要說無法判斷；本來就不開的還是不開。 */
    @Test
    public void unreadableLedgerNeverSaysOpen() {
        up.add("SOLUSDT");
        price(103, "SOLUSDT");
        assertEquals(1, board("SOLUSDT", "XRPUSDT").openCount());
        Board b = board(Board.Book.unreadable(10_000.0), "SOLUSDT", "XRPUSDT", "BTCUSDT");
        assertEquals(0, b.openCount());
        Board.Row sol = b.rows.get(0);
        assertEquals(Plan.Verdict.UNKNOWN, sol.mid.verdict);
        assertEquals("帳本讀不到，無法判斷額度", Words.shortReason(sol, sol.mid));
        assertEquals(Plan.Verdict.NO_OPEN, b.rows.get(1).mid.verdict);
        assertFalse(b.ledgerReadable);
        assertNull(b.rows.get(2).longAdvice);
        assertTrue(Words.counts(b), Words.counts(b).contains("持倉 讀不到"));
        assertEquals("持倉風險讀不到", Words.openRisk(b));
    }
}
