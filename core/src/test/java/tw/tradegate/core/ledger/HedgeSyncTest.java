package tw.tradegate.core.ledger;

import static org.junit.Assert.*;
import static tw.tradegate.core.ledger.L.*;
import static tw.tradegate.core.ledger.HedgeAuditTest.*;

import static tw.tradegate.core.ledger.HedgeLedgerTest.edit;

import org.junit.Test;
import tw.tradegate.rules.*;
import java.math.BigDecimal;
import java.util.*;

/** 第二輪審查抓到的匯入問題，加上兩支手機隨機操作再互相匯入（docs/hedge.md）。 */
public class HedgeSyncTest {
    static HedgeRequest at(HedgeRequest q, long t) { q.openedAt = t; return q; }
    static double sizes(L l) { double s = 0; for (Hedge h : l.ledger.hedges()) s += h.size.doubleValue(); return s; }

    /** 平一部分、刪掉剩下的、再用備份救回來。 */
    @Test public void restoreAfterDeletingTheRest() {
        L a = new L();
        spot(a, "60000", "1", "200000", T0);
        Hedge h = a.ledger.openHedge(hedge(Hedge.Kind.USDT, "60000", "1", "20000"));
        String backup = a.ledger.exportJson(null);
        a.ledger.closeHedge(h.id, d("0.4"), d("50000"), T0 + 2 * HOUR, false);
        a.ledger.deleteHedge(h.id);
        assertTrue(report(a, backup).contains("同一批"));
        assertEquals("平掉的留著，刪掉的不會回來", 0.4, sizes(a), 1e-9);
    }

    /** 另一支手機：A 平一部分、刪剩下的，B 還有整筆。 */
    @Test public void syncAfterDeletingTheRest() {
        L a = new L(), b = new L();
        spot(a, "60000", "1", "200000", T0);
        Hedge h = a.ledger.openHedge(hedge(Hedge.Kind.COIN, "60000", "600", "1"));
        b.ledger.importJson(a.ledger.exportJson(null));
        a.ledger.closeHedge(h.id, d("300"), d("40000"), T0 + 2 * HOUR, false);
        a.ledger.deleteHedge(h.id);
        String said = report(b, a.ledger.exportJson(null));
        assertTrue(said, said.contains("同一批") || said.contains("內容不同"));
        b.ledger.closeHedge(h.id, null, d("40000"), T0 + 2 * HOUR, false);
        assertEquals("只開過 600 張", 600, sizes(b), 1e-9);
    }

    /** 同一次平倉，兩支手機都記了：平一半，剩下的一模一樣，所以不算衝突。 */
    @Test public void bothPhonesRecordTheSamePartialClose() {
        L a = new L(), b = new L();
        spot(a, "60000", "1", "200000", T0);
        Hedge h = a.ledger.openHedge(hedge(Hedge.Kind.COIN, "60000", "600", "1"));
        b.ledger.importJson(a.ledger.exportJson(null));
        for (L l : List.of(a, b)) l.ledger.closeHedge(h.id, d("300"), d("40000"), T0 + 2 * HOUR, false);
        String said = report(b, a.ledger.exportJson(null));
        assertTrue(said, said.contains("同一批") || said.contains("內容不同"));
        assertEquals("只開過 600 張", 600, sizes(b), 1e-9);
    }

    /** 同一次賣現貨，兩支手機都記了。 */
    @Test public void bothPhonesRecordTheSamePartialSale() {
        L a = new L(), b = new L();
        Trade t = spot(a, "60000", "1", "200000", T0);
        b.ledger.importJson(a.ledger.exportJson(null));
        for (L l : List.of(a, b)) l.ledger.close(t.id, d("0.4"), d("40000"), T0 + 2 * HOUR, Trade.ExitReason.REBALANCE);
        String said = report(b, a.ledger.exportJson(null));
        assertTrue(said, said.contains("同一批") || said.contains("內容不同"));
        double q = 0;
        for (Trade x : b.ledger.trades()) q += x.qty.doubleValue();
        assertEquals("只買過 1 顆", 1, q, 1e-9);
    }

    /** 真的發生過的順序：60,000 空 0.5（10,000 保證金=3 倍），跌到 40,000 再空 0.5。先記後面那筆就補不進前面那筆。 */
    @Test public void earlierLegIsRefused() {
        String[][] legs = {{"60000", "6000"}, {"40000", "4000"}};
        for (int first = 0; first < 2; first++) {
            L l = new L();
            spot(l, "60000", "1", "200000", T0);
            String[] x = legs[first], y = legs[1 - first];
            l.ledger.openHedge(at(hedge(Hedge.Kind.USDT, x[0], "0.5", x[1]), T0 + (first + 1) * HOUR));
            try {
                l.ledger.openHedge(at(hedge(Hedge.Kind.USDT, y[0], "0.5", y[1]), T0 + (2 - first) * HOUR));
            } catch (LedgerException e) {
                fail("補記較早的單被擋");
            }
        }
    }

    /** 平倉發生在加開之前、但後來才補記：均價已經混在一起，算不準，要先提醒；全部平完還是會對。 */
    @Test public void backfilledPartialCloseIsFlagged() {
        double[] end = new double[2];
        for (int late = 0; late < 2; late++) {
            L l = new L();
            spot(l, "60000", "2", "500000", T0);
            Hedge h = l.ledger.openHedge(at(hedge(Hedge.Kind.COIN, "60000", "600", "1"), T0 + HOUR));
            HedgeRequest more = at(hedge(Hedge.Kind.COIN, "40000", "400", "1"), T0 + 3 * HOUR);
            if (late == 1) l.ledger.openHedge(more);
            assertEquals(late == 1, l.ledger.closeHedge(h.id, d("300"), d("50000"), T0 + 2 * HOUR, false).beforeAdd);
            if (late == 0) l.ledger.openHedge(more);
            assertFalse(l.ledger.closeHedge(h.id, null, d("50000"), T0 + 4 * HOUR, false).beforeAdd);
            end[late] = btc(l).spot.doubleValue();
        }
        assertEquals(end[0], end[1], 1e-7);
    }

    /** 先記了第一筆和最後一次加開，再補中間那筆：真的發生過，不能擋。比最後一次加開晚的照樣檢查。 */
    @Test public void middleLegCanBeFilledIn() {
        L l = new L();
        spot(l, "60000", "1", "200000", T0);
        l.ledger.openHedge(at(hedge(Hedge.Kind.USDT, "50000", "0.3", "3000"), T0 + HOUR));
        l.ledger.openHedge(at(hedge(Hedge.Kind.USDT, "40000", "0.3", "3000"), T0 + 5 * HOUR));
        HedgeRequest q = at(hedge(Hedge.Kind.USDT, "60000", "0.2", "1500"), T0 + 6 * HOUR);
        rejects(LedgerException.Code.HEDGE_MARGIN, () -> l.ledger.openHedge(q));
        q.openedAt = T0 + 3 * HOUR;
        assertEquals(0.8, l.ledger.openHedge(q).size.doubleValue(), 1e-9);
    }

    /** 避險賺到的幣後來整筆被另一次避險賠掉：來源被改寫，同一批認不出來。 */
    @Test public void profitLotLosesItsOrigin() {
        L a = new L(), b = new L();
        Trade t = spot(a, "60000", "1", "200000", T0);
        Hedge h = a.ledger.openHedge(hedge(Hedge.Kind.COIN, "60000", "600", "1"));
        b.ledger.importJson(a.ledger.exportJson(null));
        a.ledger.closeHedge(h.id, null, d("55000"), T0 + 2 * HOUR, false); // 賺約 0.089
        String profit = null;
        for (Trade x : a.ledger.trades()) if (h.id.equals(x.hedge)) profit = x.id;
        assertNotNull(profit);
        a.ledger.close(t.id, d("55000"), T0 + 3 * HOUR, Trade.ExitReason.REBALANCE);
        spot(a, "55000", "1", "200000", T0 + 4 * HOUR);
        Hedge g = a.ledger.openHedge(at(hedge(Hedge.Kind.COIN, "55000", "550", "1"), T0 + 5 * HOUR));
        a.ledger.closeHedge(g.id, null, d("70000"), T0 + 6 * HOUR, false); // 賠約 0.216
        String said = report(b, a.ledger.exportJson(null));
        assertTrue(said, said.contains("同一批") || said.contains("內容不同"));
        assertNull("第一張避險在 B 還沒平，它賺的幣不能先進來", b.ledger.trade(profit));
        Set<String> hs = new HashSet<>();
        for (Hedge x : b.ledger.hedges()) if (!x.isOpen()) hs.add(x.id);
        for (Trade x : b.ledger.trades()) if (x.hedge != null) assertTrue("付掉的幣沒有對應的已平避險", hs.contains(x.hedge));
    }

    // ---- 隨機：兩支手機各做各的，再互相匯入 ----

    static final class Phone { final L l = new L(); }
    static int merges, mixed, coinsOff, crashed, deletes, tops, sameRest;

    @Test public void randomMergesWithDelete() { run(true); }
    @Test public void randomMergesWithoutDelete() { run(false); }

    static void run(boolean delete) {
        merges = mixed = coinsOff = crashed = deletes = tops = sameRest = 0;
        String firstMixed = null, firstCoins = null;
        for (int seed = 0; seed < 300; seed++) {
            Random r = new Random(seed);
            Map<String, BigDecimal> buys = new HashMap<>(), missing = new HashMap<>();
            L a = new L(), b = new L();
            long[] now = {T0};
            double[] px = {60000};
            act(a, r, buys, missing, now, px, 4, delete);
            b.ledger.importJson(a.ledger.exportJson(null));
            act(a, r, buys, missing, now, px, 1 + r.nextInt(7), delete);
            act(b, r, buys, missing, now, px, r.nextInt(5), delete);
            assertCoins("before " + seed, a, buys, missing); assertCoins("before " + seed, b, buys, missing);
            Map<String, Set<Object>> was = groups(b), file = groups(a);
            try { b.ledger.importJson(a.ledger.exportJson(null)); } catch (RuntimeException e) { crashed++; System.out.println("crash " + seed + " " + e); continue; }
            merges++;
            for (Map.Entry<String, Set<Object>> g : groups(b).entrySet()) {
                if (!g.getValue().equals(was.get(g.getKey())) && !g.getValue().equals(file.get(g.getKey()))) {
                    Object ra = a.ledger.trade(g.getKey()) != null ? a.ledger.trade(g.getKey()) : a.ledger.hedge(g.getKey());
                    Object rb = b.ledger.trade(g.getKey()) != null ? b.ledger.trade(g.getKey()) : b.ledger.hedge(g.getKey());
                    if (ra != null && ra.equals(rb)) sameRest++; // 兩支手機剩下的一樣，分出來的不一樣
                    mixed++; if (firstMixed == null) { firstMixed = "seed " + seed; }
                    break;
                }
            }
            String off = coins(b, buys, missing);
            if (off != null) { coinsOff++; if (firstCoins == null) firstCoins = "seed " + seed + " " + off; }
            assertTrue(b.ledger.brokenBackups().isEmpty());
        }
        assertEquals(0, mixed + coinsOff + crashed);
    }

    static Map<String, Set<Object>> groups(L l) {
        Map<String, Set<Object>> m = new HashMap<>();
        for (Trade t : l.ledger.trades()) m.computeIfAbsent(t.from == null ? t.id : t.from, k -> new HashSet<>()).add(t);
        for (Hedge t : l.ledger.hedges()) m.computeIfAbsent(t.from == null ? t.id : t.from, k -> new HashSet<>()).add(t);
        return m;
    }
    static void assertCoins(String w, L l, Map<String, BigDecimal> buys, Map<String, BigDecimal> missing) { String s = coins(l, buys, missing); if (s != null) fail(w + " " + s); }
    /** 買的 + 避險賺賠 = 還在的 + 自己賣掉的 */
    static String coins(L l, Map<String, BigDecimal> buys, Map<String, BigDecimal> missing) {
        BigDecimal in = BigDecimal.ZERO, out = in;
        for (Trade t : l.ledger.trades()) {
            if (t.from == null && buys.containsKey(t.id)) in = in.add(buys.get(t.id));
            if (t.isOpen() || t.exitReason != Trade.ExitReason.HEDGE_LOSS) out = out.add(t.qty);
        }
        for (Hedge h : l.ledger.hedges()) if (!h.isOpen() && h.kind == Hedge.Kind.COIN)
            in = in.add(h.pnl().setScale(8, java.math.RoundingMode.HALF_UP)).add(missing.getOrDefault(h.id + h.closedAt, BigDecimal.ZERO));
        return in.subtract(out).abs().doubleValue() > 1e-7 ? "expected " + in.toPlainString() + " book " + out.toPlainString() : null;
    }

    static void act(L l, Random r, Map<String, BigDecimal> buys, Map<String, BigDecimal> missing, long[] now, double[] px, int n, boolean delete) {
        for (int i = 0; i < n; i++) {
            now[0] += HOUR; px[0] *= Math.exp(r.nextGaussian() * .12);
            BigDecimal p = BigDecimal.valueOf(Math.round(px[0]));
            List<Hedge> open = new ArrayList<>(btc(l).hedges);
            List<Trade> lots = new ArrayList<>();
            for (Trade t : l.ledger.trades()) if (t.isOpen()) lots.add(t);
            int k = lots.isEmpty() ? 0 : r.nextInt(9);
            try {
                if (k == 0) {
                    Trade t = spot(l, p.toPlainString(), "" + (1 + r.nextInt(3)), "9999999", now[0]);
                    buys.put(t.id, t.qty);
                } else if (k == 1) {
                    Trade t = lots.get(r.nextInt(lots.size()));
                    l.ledger.close(t.id, r.nextBoolean() ? null : t.qty.multiply(d("0.5")), p, now[0], Trade.ExitReason.MANUAL);
                } else if (k <= 4) {
                    boolean c = r.nextInt(3) > 0;
                    l.ledger.openHedge(at(hedge(c ? Hedge.Kind.COIN : Hedge.Kind.USDT, p.toPlainString(), c ? "" + (100 + r.nextInt(900)) : "0.5", c ? "1" : "20000"), now[0]));
                } else if (!open.isEmpty()) {
                    Hedge h = open.get(r.nextInt(open.size()));
                    if (k == 5) { edit(l.ledger, h.id, h.margin.add(d("0.1")), null, d("0.001"), "x"); tops++; }
                    else if (k == 6 && delete) { l.ledger.deleteHedge(h.id); deletes++; }
                    else {
                        BigDecimal part = r.nextBoolean() ? null : h.kind == Hedge.Kind.COIN ? BigDecimal.valueOf(1 + r.nextInt(h.size.intValue())) : h.size.multiply(d("0.5"));
                        Ledger.HedgeClose c = l.ledger.closeHedge(h.id, part, p, now[0], btc(l).dead(h.kind, p));
                        missing.put(c.closed.id + c.closed.closedAt, c.missing);
                    }
                }
            } catch (LedgerException e) { /* 拒絕就算了 */ }
        }
    }
}
