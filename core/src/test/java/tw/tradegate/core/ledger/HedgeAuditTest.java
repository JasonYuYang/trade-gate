package tw.tradegate.core.ledger;

import static org.junit.Assert.*;
import static tw.tradegate.core.ledger.L.*;

import static tw.tradegate.core.ledger.HedgeLedgerTest.edit;

import org.junit.Test;

import tw.tradegate.rules.*;

import java.math.BigDecimal;
import java.util.*;

/** 獨立審查時抓到的問題，加上和另一個獨立帳戶的隨機對帳（docs/hedge.md）。 */
public class HedgeAuditTest {
    static Trade spot(L l, String entry, String qty, String equity, long at) {
        OpenRequest q = longTerm("BTCUSDT");
        q.entry = d(entry); q.qty = d(qty); q.equity = d(equity); q.openedAt = at;
        return l.ledger.open(q);
    }
    static HedgeRequest hedge(Hedge.Kind k, String e, String s, String m) { return HedgeLedgerTest.hedge(k, e, s, m); }
    static Exposure btc(L l) { return l.ledger.exposure("BTCUSDT"); }
    static String report(L l, String json) {
        ImportReport r = l.ledger.importJson(json);
        return LedgerWords.report(r, true).toString();
    }

    @Test public void syncAfterPartialSpotSale() {
        L a = new L(), b = new L();
        Trade t = spot(a, "60000", "1", "200000", T0);
        b.ledger.importJson(a.ledger.exportJson(null));
        a.ledger.close(t.id, d("0.4"), d("70000"), T0 + HOUR, Trade.ExitReason.REBALANCE);
        assertTrue(report(b, a.ledger.exportJson(null)).contains("同一批"));
        BigDecimal all = BigDecimal.ZERO;
        for (Trade x : b.ledger.trades()) all = all.add(x.qty);
        assertEquals("只買過 1 顆", 0, all.compareTo(BigDecimal.ONE));
    }

    @Test public void syncAfterPartialHedgeClose() {
        L a = new L(), b = new L();
        spot(a, "60000", "1", "200000", T0);
        Hedge h = a.ledger.openHedge(hedge(Hedge.Kind.USDT, "60000", "1", "20000"));
        b.ledger.importJson(a.ledger.exportJson(null));
        a.ledger.closeHedge(h.id, d("0.4"), d("50000"), T0 + 2 * HOUR, false);
        assertTrue(report(b, a.ledger.exportJson(null)).contains("同一批"));
        b.ledger.closeHedge(h.id, null, d("50000"), T0 + 2 * HOUR, false);
        BigDecimal pnl = BigDecimal.ZERO, size = BigDecimal.ZERO;
        for (Hedge x : b.ledger.hedges()) { pnl = pnl.add(x.pnl()); size = size.add(x.size); }
        assertEquals("只開過 1 顆", 0, size.compareTo(BigDecimal.ONE));
    }

    @Test public void syncAfterCoinProfit() {
        L a = new L(), b = new L();
        spot(a, "60000", "1", "200000", T0);
        Hedge h = a.ledger.openHedge(hedge(Hedge.Kind.COIN, "60000", "600", "1"));
        b.ledger.importJson(a.ledger.exportJson(null));
        a.ledger.closeHedge(h.id, null, d("40000"), T0 + 2 * HOUR, false);
        assertTrue(report(b, a.ledger.exportJson(null)).contains("同一批"));
        b.ledger.closeHedge(h.id, null, d("40000"), T0 + 2 * HOUR, false);
        assertEquals(0, btc(a).spot.compareTo(btc(b).spot));
    }

    @Test public void syncAfterCoinLoss() {
        L a = new L(), b = new L();
        spot(a, "60000", "1", "200000", T0);
        Hedge h = a.ledger.openHedge(hedge(Hedge.Kind.COIN, "60000", "600", "1"));
        b.ledger.importJson(a.ledger.exportJson(null));
        a.ledger.closeHedge(h.id, null, d("120000"), T0 + 2 * HOUR, false);
        assertTrue(report(b, a.ledger.exportJson(null)).contains("同一批"));
        BigDecimal all = BigDecimal.ZERO;
        for (Trade x : b.ledger.trades()) all = all.add(x.qty);
        assertEquals(0, all.compareTo(BigDecimal.ONE));
    }

    /** 套牢：90,000 買 1 顆，40,000 避險，漲回 80,000 平倉。 */
    @Test public void hedgeLossPollutesLongTermResults() {
        L l = new L();
        spot(l, "90000", "1", "100000", T0);
        Hedge h = l.ledger.openHedge(hedge(Hedge.Kind.COIN, "40000", "400", "1"));
        l.ledger.closeHedge(h.id, null, d("80000"), T0 + 2 * HOUR, false);
        Stats s = l.ledger.stats(Strategy.LONG_TERM, MAJORS, 0.005);
        L w = new L();
        spot(w, "60000", "1", "200000", T0);
        Hedge g = w.ledger.openHedge(hedge(Hedge.Kind.COIN, "60000", "600", "1"));
        w.ledger.closeHedge(g.id, null, d("120000"), T0 + 2 * HOUR, false);
        Stats x = w.ledger.stats(Strategy.LONG_TERM, MAJORS, 0.005);
        assertEquals("避險不進長期成績", 0, s.count + x.count);
    }

    /** 占比較高：總資金 100,000，69,000 買 1 顆；10,000 避險全部、30,000 平倉，連做三次。 */
    @Test public void hedgeLossTripsTheLongTermStopLine() {
        L l = new L();
        spot(l, "69000", "1", "100000", T0);
        long at = T0 + HOUR;
        for (int i = 0; i < 3; i++) {
            BigDecimal have = btc(l).spot;
            HedgeRequest q = hedge(Hedge.Kind.COIN, "10000", have.multiply(d("100")).setScale(0, java.math.RoundingMode.DOWN).toPlainString(), have.toPlainString());
            q.openedAt = at;
            Hedge h = l.ledger.openHedge(q);
            assertFalse(h.beyondSpot);
            l.ledger.closeHedge(h.id, null, d("30000"), at + HOUR, false);
            at += 2 * HOUR;
            Stats s = l.ledger.stats(Strategy.LONG_TERM, MAJORS, 0.005);
        }
        assertEquals(DrawdownLines.Level.NORMAL, l.ledger.stats(Strategy.LONG_TERM, MAJORS, 0.005).level);
    }

    /** 69,000 買 1 顆、總資金 140,000（占比不到 50%）；16,000 避險全部、漲回 32,000 平倉，做兩次。USDT 本位同樣操作當對照。 */
    @Test public void hedgeLossHaltsLongTerm() {
        for (Hedge.Kind k : Hedge.Kind.values()) {
            L l = new L();
            spot(l, "69000", "1", "140000", T0);
            long at = T0 + HOUR;
            for (int i = 0; i < 4; i++) {
                BigDecimal have = btc(l).spot;
                boolean c = k == Hedge.Kind.COIN;
                HedgeRequest q = hedge(k, "16000", c ? have.multiply(d("160")).setScale(0, java.math.RoundingMode.DOWN).toPlainString() : have.toPlainString(), c ? have.toPlainString() : "40000");
                q.openedAt = at;
                Hedge h = l.ledger.openHedge(q);
                l.ledger.closeHedge(h.id, null, d("32000"), at + HOUR, false);
                at += 2 * HOUR;
                Stats s = l.ledger.stats(Strategy.LONG_TERM, MAJORS, 0.005);
            }
            assertEquals(k.name(), DrawdownLines.Level.NORMAL, l.ledger.stats(Strategy.LONG_TERM, MAJORS, 0.005).level);
        }
    }

    /** 另外開的 JVM 用：把存檔寫到檔案、或讀檔案看會不會被當成壞掉。 */
    @Test public void fileForOtherBuild() throws Exception {
        java.nio.file.Path dir = java.nio.file.Paths.get("/tmp/claude-0/s/431783691103/scratchpad/review1/files");
        java.nio.file.Files.createDirectories(dir);
        L l = new L();
        spot(l, "60000", "1", "200000", T0);
        l.ledger.openHedge(hedge(Hedge.Kind.USDT, "60000", "1", "480"));
        java.nio.file.Files.writeString(dir.resolve("hedge.json"), l.kv.map.get(Ledger.KEY));
        L p = new L();
        Trade t = spot(p, "60000", "1", "200000", T0);
        p.ledger.close(t.id, d("0.4"), d("70000"), T0 + HOUR, Trade.ExitReason.REBALANCE);
        java.nio.file.Files.writeString(dir.resolve("partial.json"), p.kv.map.get(Ledger.KEY));
        L b = new L();
        spot(b, "100", "1", "200000", T0);
        b.ledger.open(shortBtc());
        java.nio.file.Files.writeString(dir.resolve("both.json"), b.kv.map.get(Ledger.KEY));
    }

    @Test public void partialSalesInflateCount() {
        L l = new L();
        Trade t = spot(l, "60000", "1", "200000", T0);
        for (int i = 1; i <= 4; i++) l.ledger.close(t.id, d("0.2"), d("50000"), T0 + i * HOUR, Trade.ExitReason.REBALANCE);
        l.ledger.close(t.id, d("50000"), T0 + 5 * HOUR, Trade.ExitReason.REBALANCE);
        Stats s = l.ledger.stats(Strategy.LONG_TERM, MAJORS, 0.005);
        L w = new L();
        Trade u = spot(w, "60000", "1", "200000", T0);
        w.ledger.close(u.id, d("50000"), T0 + 5 * HOUR, Trade.ExitReason.REBALANCE);
        Stats x = w.ledger.stats(Strategy.LONG_TERM, MAJORS, 0.005);
    }

    @Test public void signalShortWhileUncovered() {
        L l = new L();
        Trade t = spot(l, "100", "10", "100000", T0);
        l.ledger.openHedge(hedge(Hedge.Kind.USDT, "100", "10", "500"));
        l.ledger.close(t.id, d("5"), d("100"), T0 + 2 * HOUR, Trade.ExitReason.REBALANCE);
        assertFalse(l.ledger.account(null).shortAllowed.contains("BTCUSDT"));
        OpenRequest q = shortBtc();
        q.equity = d("100000");
        Trade s = l.ledger.open(q);
        assertFalse("這個幣不能再加空，至少要擋或標違規", kinds(s).isEmpty());
    }

    @Test public void lossComesFromTheEarliestLot() {
        L l = new L();
        Trade late = spot(l, "90000", "1", "500000", T0 + HOUR / 2), early = spot(l, "30000", "1", "500000", T0);
        Hedge h = l.ledger.openHedge(hedge(Hedge.Kind.COIN, "60000", "600", "1"));
        l.ledger.closeHedge(h.id, null, d("80000"), T0 + 2 * HOUR, false);
        assertEquals(d("1"), l.ledger.trade(late.id).qty);
    }

    /** 全倉帳戶 0.5 顆，分兩次各開 300 張；畫面說全倉就填總數。 */
    @Test public void crossMarginCountedTwice() {
        L l = new L();
        spot(l, "60000", "1", "200000", T0);
        l.ledger.openHedge(hedge(Hedge.Kind.COIN, "60000", "300", "0.5"));
        l.ledger.openHedge(hedge(Hedge.Kind.COIN, "60000", "300", "0.5"));
        double real = 60000 * 0.995 / (1 - 0.5);
    }

    /** 押的幣比現貨多：規格說押的是長期現貨的一部分。 */
    @Test public void pledgedMoreThanSpot() {
        L l = new L();
        spot(l, "60000", "1", "200000", T0);
        Hedge h = l.ledger.openHedge(hedge(Hedge.Kind.COIN, "60000", "600", "5"));
    }

    /** 隨機操作，逐步和獨立的帳戶對帳。 */
    @Test public void randomSequences() {
        int ops = 0, refused = 0, liq = 0, parts = 0, same = 0; double worst = 0;
        Map<String, Integer> why = new TreeMap<>();
        for (int seed = 0; seed < 400; seed++) {
            Random r = new Random(seed);
            L l = new L();
            Sim s = new Sim();
            double price = 60000; long at = T0;
            for (int i = 0; i < 40; i++) {
                at += HOUR; price *= Math.exp(r.nextGaussian() * .06);
                String p = String.format(Locale.ROOT, "%.2f", price);
                double px = Double.parseDouble(p);
                List<Hedge> open = new ArrayList<>(btc(l).hedges);
                int k = i == 0 ? 0 : r.nextInt(6);
                try {
                    if (k == 0) {
                        String q = String.format(Locale.ROOT, "%.5f", .01 + r.nextDouble());
                        spot(l, p, q, "9999999", at);
                        s.coin += Double.parseDouble(q); s.usd -= Double.parseDouble(q) * px * 1.0013;
                    } else if (k == 1) {
                        Trade t = null;
                        for (Trade x : l.ledger.trades()) if (x.isOpen()) t = x;
                        if (t == null) continue;
                        BigDecimal part = r.nextBoolean() ? null : t.qty.multiply(d("0.37")).setScale(8, java.math.RoundingMode.UP).min(t.qty);
                        double q = (part == null ? t.qty : part).doubleValue();
                        l.ledger.close(t.id, part, d(p), at, Trade.ExitReason.MANUAL);
                        s.coin -= q; s.usd += q * px * .9987;
                    } else if (k <= 3) {
                        boolean c = r.nextBoolean();
                        String size = c ? "" + (1 + r.nextInt(600)) : String.format(Locale.ROOT, "%.4f", .001 + r.nextDouble());
                        double usd = c ? Double.parseDouble(size) * 100 : Double.parseDouble(size) * px;
                        String m = String.format(Locale.ROOT, "%.8f", (c ? usd / px : usd) * (.02 + r.nextDouble()));
                        HedgeRequest q = hedge(c ? Hedge.Kind.COIN : Hedge.Kind.USDT, p, size, m); q.openedAt = at;
                        Hedge h = l.ledger.openHedge(q);
                        double n = Double.parseDouble(size), mm = Double.parseDouble(m);
                        double[] x = s.pos.get(h.id);
                        if (x == null) {
                            s.pos.put(h.id, new double[] {c ? 1 : 0, px, n, mm, 0, 0});
                        } else { // 加開併倉：名目合計 ÷ 顆數合計
                            x[1] = c ? (x[2] + n) / (x[2] / x[1] + n / px) : (x[2] * x[1] + n * px) / (x[2] + n);
                            x[2] += n;
                            x[3] += mm;
                        }
                    } else if (!open.isEmpty()) {
                        Hedge h = open.get(r.nextInt(open.size()));
                        double[] x = s.pos.get(h.id);
                        if (k == 4) {
                            String f = String.format(Locale.ROOT, "%.8f", x[3] * .02 * (r.nextDouble() - .7));
                            edit(l.ledger, h.id, null, null, d(f), ""); x[4] = Double.parseDouble(f) - x[5];
                        } else {
                            boolean dead = btc(l).dead(h.kind, d(p));
                            BigDecimal part = null;
                            if (!dead && r.nextBoolean()) part = h.kind == Hedge.Kind.COIN ? BigDecimal.valueOf(1 + r.nextInt(h.size.intValue())) : h.size.multiply(d("0.3"));
                            double w = part == null ? 1 : part.doubleValue() / h.size.doubleValue();
                            Ledger.HedgeClose c = l.ledger.closeHedge(h.id, part, d(p), at, dead);
                            if (dead) liq++; if (part != null) parts++;
                            double got = s.close(h.id, w, px, dead);
                            assertEquals("seed " + seed, got, c.closed.pnl().doubleValue(), 1e-6 * Math.max(1, Math.abs(got)));
                            s.coin += c.missing.doubleValue(); // 帳本沒有的，另外回報
                        }
                    }
                    ops++;
                } catch (LedgerException e) { refused++; why.merge(e.getMessage().replaceAll("[0-9].*", ""), 1, Integer::sum); }
                worst = Math.max(worst, Math.abs(s.coin - btc(l).spot.doubleValue()));
                assertEquals("seed " + seed + " step " + i, s.coin, btc(l).spot.doubleValue(), 2e-6);
                assertTrue(l.ledger.brokenBackups().isEmpty());
            }
            L o = new L();
            o.ledger.importJson(l.ledger.exportJson(null));
            assertEquals(l.ledger.trades(), o.ledger.trades()); assertEquals(l.ledger.hedges(), o.ledger.hedges());
            assertEquals(0, o.ledger.importJson(l.ledger.exportJson(null)).added);
            same++;
        }
    }

    static final class Sim {
        double coin, usd; final Map<String, double[]> pos = new HashMap<>();
        double close(String id, double w, double p, boolean dead) {
            double[] x = pos.get(id);
            boolean c = x[0] == 1;
            double n = c ? x[2] * 100 * w : x[2] * w, m = x[3] * w, f = x[4] * w, pnl;
            if (c) pnl = dead ? -m - n / x[1] * .0008 + f : n / p * (1 - .0008) - n / x[1] * (1 + .0008) + f;
            else pnl = dead ? -m - n * x[1] * .0008 + f : n * x[1] * (1 - .0008) - n * p * (1 + .0008) + f;
            if (w == 1) pos.remove(id); else { x[2] *= 1 - w; x[3] -= m; x[4] -= f; x[5] += f; }
            if (c) coin += pnl; else usd += pnl;
            return pnl;
        }
    }
}
