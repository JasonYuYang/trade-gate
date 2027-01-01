package tw.tradegate.core.ledger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static tw.tradegate.core.ledger.L.HOUR;
import static tw.tradegate.core.ledger.L.T0;
import static tw.tradegate.core.ledger.L.WIDE;
import static tw.tradegate.core.ledger.L.d;
import static tw.tradegate.core.ledger.L.longTerm;
import static tw.tradegate.core.ledger.L.mid;
import static tw.tradegate.core.ledger.L.rejects;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import tw.tradegate.core.ledger.LedgerException.Code;
import tw.tradegate.rules.Direction;
import tw.tradegate.rules.DrawdownLines;
import tw.tradegate.rules.Gate;
import tw.tradegate.rules.Strategy;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.function.Consumer;

public class TransferTest {
    /** 亂數做一堆合法操作，匯出再匯入到空的手機，內容和統計要一模一樣。 */
    @Test
    public void exportImportRoundTrip() {
        String[] coins = {"BTCUSDT", "ETHUSDT", "SOLUSDT", "1000SATSUSDT", "幣安人生USDT"};
        String[] notes = {"", "=1+1", "a,\"b\"\r\n中文 😀", "\u0000\u2028</script>", null};
        int closed = 0, resets = 0;
        for (int seed = 0; seed < 150; seed++) {
            Random rnd = new Random(seed);
            L a = new L();
            for (int step = 0; step < 60; step++) {
                long at = T0 + step * HOUR;
                List<tw.tradegate.core.Holding> held = a.ledger.holdings();
                try {
                    if (held.isEmpty() || rnd.nextInt(3) == 0) {
                        String coin = coins[rnd.nextInt(coins.length)];
                        OpenRequest q = rnd.nextInt(4) == 0 ? longTerm(coin) : mid(coin);
                        q.entry = BigDecimal.valueOf(Math.pow(10, rnd.nextDouble() * 12 - 7));
                        q.qty = BigDecimal.valueOf(Math.pow(10, rnd.nextDouble() * 6 - 3));
                        q.openedAt = at;
                        q.note = notes[rnd.nextInt(notes.length)];
                        if (q.strategy != Strategy.LONG_TERM) {
                            boolean down = rnd.nextBoolean();
                            q.direction = down ? Direction.SHORT : Direction.LONG;
                            if (down && rnd.nextBoolean()) q.strategy = Strategy.SHORT;
                            q.stop = q.entry.multiply(BigDecimal.valueOf(down ? 1 + rnd.nextDouble() : rnd.nextDouble()));
                            q.stop = q.stop.round(new java.math.MathContext(17));
                            q.risk = rnd.nextDouble() * 0.03 + 1e-9;
                            q.rewardRisk = rnd.nextDouble() * 7 + 0.1;
                            q.gate = Gate.Decision.values()[rnd.nextInt(4)];
                        }
                        a.ledger.open(q);
                    } else {
                        tw.tradegate.core.Holding h = held.get(rnd.nextInt(held.size()));
                        BigDecimal p = BigDecimal.valueOf(h.entry * (0.5 + rnd.nextDouble()));
                        if (rnd.nextBoolean()) {
                            a.ledger.close(h.id, p, at,
                                    Trade.ExitReason.values()[rnd.nextInt(Trade.ExitReason.values().length)]);
                        } else {
                            a.ledger.moveStop(h.id, p, at);
                        }
                    }
                    a.ledger.acknowledgeHalt(Strategy.MID, WIDE, 0.005);
                } catch (LedgerException e) {
                    // 亂數碰到不合法的操作：略過，帳本不該被改壞
                    assertTrue(e.code != Code.BAD_FILE);
                }
            }
            assertTrue(a.ledger.brokenBackups().isEmpty());
            closed += a.ledger.stats(null, WIDE, 0.005).count;
            resets += a.ledger.haltResets().size();
            String watch = seed % 2 == 0 ? null : "{\"list\":[\"BTCUSDT\"],\"n\":\"" + seed + "\"}";
            String file = a.ledger.exportJson(watch);
            L b = new L();
            ImportReport r = b.ledger.importJson(file);
            assertEquals(a.ledger.trades(), b.ledger.trades());
            assertEquals(a.ledger.haltResets(), b.ledger.haltResets());
            assertEquals(a.ledger.trades().size(), r.added);
            assertEquals(watch, r.watchlist);
            assertTrue(r.conflicts.isEmpty());
            Stats x = a.ledger.stats(Strategy.MID, WIDE, 0.005), y = b.ledger.stats(Strategy.MID, WIDE, 0.005);
            assertEquals(x.drawdown, y.drawdown, 0);
            assertEquals(x.level, y.level);
            assertEquals(x.pnl, y.pnl);
            // 再匯入一次什麼都不變
            String before = b.kv.get("ledger");
            r = b.ledger.importJson(file);
            assertEquals(0, r.added);
            assertEquals(a.ledger.trades().size(), r.same);
            assertEquals(before, b.kv.get("ledger"));
            assertTrue(new JSONObject(file).similar(new JSONObject(b.ledger.exportJson(watch))));
        }
        // 確定亂數真的走到出場和停手確認
        assertTrue(closed > 1000 && resets > 20);
    }

    @Test
    public void mergeKeepsLocalAndReportsConflicts() {
        L a = new L();
        String changed = a.ledger.open(mid("SOLUSDT")).id;
        String same = a.ledger.open(mid("ETHUSDT")).id;
        L b = new L();
        b.ledger.importJson(a.ledger.exportJson(null));
        // 兩邊各自往前走
        b.ledger.close(changed, d("120"), T0 + 1, Trade.ExitReason.MANUAL);
        String btcHere = b.ledger.open(mid("BTCUSDT")).id;
        a.ledger.moveStop(changed, d("95"), T0 + 1);
        String btcThere = a.ledger.open(mid("BTCUSDT")).id;
        String fresh = a.ledger.open(mid("XRPUSDT")).id;

        String file = a.ledger.exportJson(null), before = b.kv.get("ledger");
        ImportReport p = b.ledger.previewImport(file);
        assertEquals("預覽不能寫入", before, b.kv.get("ledger"));
        ImportReport r = b.ledger.importJson(file);
        for (ImportReport x : List.of(p, r)) {
            assertEquals(1, x.added);
            assertEquals(1, x.same);
            assertEquals(2, x.conflicts.size());
            assertEquals(changed, x.conflicts.get(0).id);
            assertEquals(ImportReport.Why.DIFFERENT, x.conflicts.get(0).why);
            assertEquals(btcThere, x.conflicts.get(1).id);
            assertEquals(ImportReport.Why.COIN_ALREADY_OPEN, x.conflicts.get(1).why);
        }
        assertFalse(b.ledger.trade(changed).isOpen());
        assertTrue(b.ledger.trade(btcHere).isOpen());
        assertNull(b.ledger.trade(btcThere));
        assertEquals(4, b.ledger.trades().size());
        assertTrue(b.ledger.trade(same).isOpen() && b.ledger.trade(fresh).isOpen());
    }

    /** 檔案裡的停手確認，不能讓手機上另一個版本的虧損跟著不算。 */
    @Test
    public void importedAcknowledgementDoesNotCoverConflictingTrades() {
        L a = new L();
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            OpenRequest q = mid("SOLUSDT");
            q.openedAt = T0 + i * HOUR;
            String id = a.ledger.open(q).id;
            a.ledger.close(id, d("99"), q.openedAt, Trade.ExitReason.MANUAL);
            ids.add(id);
        }
        L b = new L();
        b.ledger.importJson(a.ledger.exportJson(null));
        b.ledger.setNote(ids.get(0), "手機上改過");
        a.ledger.acknowledgeHalt(Strategy.MID, WIDE, 0.005);
        b.ledger.importJson(a.ledger.exportJson(null));
        b.ledger.importJson(a.ledger.exportJson(null));
        assertEquals(1, b.ledger.haltResets().size());
        assertEquals(19, b.ledger.haltResets().get(0).tradeIds.size());
        assertEquals(1, b.ledger.stats(Strategy.MID, WIDE, 0.005).lossStreak);
        assertEquals(DrawdownLines.Level.NORMAL, b.ledger.stats(Strategy.MID, WIDE, 0.005).level);
    }

    @Test
    public void anyBadFieldRejectsTheWholeFile() {
        L a = new L();
        a.ledger.open(mid("ETHUSDT"));
        String second = a.ledger.open(mid("SOLUSDT")).id;
        a.ledger.moveStop(second, d("95"), T0 + 5);
        a.ledger.close(second, d("95"), T0 + 6, Trade.ExitReason.STOP_HIT);
        String good = a.ledger.exportJson("w");
        L b = new L();
        List<Consumer<JSONObject>> changes = new ArrayList<>(List.of(
                t -> t.remove("id"), t -> t.put("id", " "), t -> t.put("symbol", "solusdt"), t -> t.put("symbol", 5),
                t -> t.put("strategy", "SWING"), t -> t.put("market", JSONObject.NULL), t -> t.put("direction", "SHORT"),
                t -> t.put("entry", 100), t -> t.put("entry", "-100"), t -> t.put("entry", "NaN"),
                t -> t.put("qty", "0"), t -> t.put("qty", "1e999999999"), t -> t.put("equity", ""),
                t -> t.put("costRate", "1"), t -> t.put("risk", "1.1"), t -> t.remove("risk"), t -> t.remove("rewardRisk"),
                t -> t.put("openedAt", "1"), t -> t.put("openedAt", T0 + 1), t -> t.put("openedAt", 1.5),
                t -> t.put("stops", new JSONArray()), t -> t.remove("stops"),
                t -> t.getJSONArray("stops").getJSONObject(0).put("price", "100"),
                t -> t.getJSONArray("stops").getJSONObject(1).put("at", T0 - 1),
                t -> t.put("violations", new JSONArray().put(new JSONObject().put("kind", "LAZY").put("at", T0))),
                t -> t.put("exit", "0"), t -> t.remove("exit"), t -> t.remove("exitReason"),
                t -> t.put("closedAt", T0 - 1), t -> t.put("closedAt", Long.MAX_VALUE), t -> t.put("exitReason", "LUCK"),
                t -> t.remove("note"), t -> t.put("strategy", "LONG_TERM")));
        for (int i = 0; i < changes.size(); i++) {
            JSONObject o = new JSONObject(good);
            changes.get(i).accept(o.getJSONArray("trades").getJSONObject(1));
            String text = o.toString();
            rejects(Code.BAD_FILE, () -> b.ledger.importJson(text));
            assertTrue("change " + i, b.kv.map.isEmpty());
        }
        List<Consumer<JSONObject>> whole = List.of(
                o -> o.remove("trades"), o -> o.put("format", "x"), o -> o.remove("version"), o -> o.put("version", 0),
                o -> o.put("version", "1"), o -> o.put("watchlist", 1), o -> o.remove("resets"),
                o -> o.getJSONArray("trades").put(1),
                o -> o.getJSONArray("trades").put(o.getJSONArray("trades").getJSONObject(0)),
                // 同一個幣有兩筆未結束
                o -> o.getJSONArray("trades").put(new JSONObject(
                        o.getJSONArray("trades").getJSONObject(0).toString()).put("id", "other")),
                o -> o.getJSONArray("resets").put(reset("nobody", "MID")),
                o -> o.getJSONArray("resets").put(reset(second, "SHORT")),
                o -> o.getJSONArray("resets").put(reset(o.getJSONArray("trades").getJSONObject(0).getString("id"), "MID")));
        for (Consumer<JSONObject> c : whole) {
            JSONObject o = new JSONObject(good);
            c.accept(o);
            rejects(Code.BAD_FILE, () -> b.ledger.importJson(o.toString()));
        }
        for (String s : new String[] {null, "", "[]", "null", good.substring(0, good.length() / 2)}) {
            rejects(Code.BAD_FILE, () -> b.ledger.importJson(s));
        }
        assertTrue(b.kv.map.isEmpty());
        assertEquals(2, b.ledger.importJson("\uFEFF" + good).added);
    }

    private static JSONObject reset(String id, String strategy) {
        return new JSONObject().put("strategy", strategy).put("at", T0).put("drawdown", "0.3").put("lossStreak", 1)
                .put("trades", new JSONArray().put(id));
    }

    @Test
    public void newerFileIsRejected() {
        L a = new L();
        a.ledger.open(mid("SOLUSDT"));
        JSONObject o = new JSONObject(a.ledger.exportJson(null)).put("version", 3);
        o.remove("trades");
        L b = new L();
        rejects(Code.NEWER_VERSION, () -> b.ledger.importJson(o.toString()));
        rejects(Code.NEWER_VERSION, () -> b.ledger.previewImport(o.toString()));
        assertTrue(b.kv.map.isEmpty());
    }

    @Test
    public void backupListIsLocalAndNotExported() {
        L a = new L();
        a.kv.map.put("ledger", "junk");
        assertEquals(1, a.ledger.brokenBackups().size());
        String file = a.ledger.exportJson(null);
        assertFalse(file.contains("backups"));
        L b = new L();
        b.ledger.importJson(file);
        assertTrue(b.ledger.brokenBackups().isEmpty());
    }

    // ── CSV ──

    @Test
    public void csvIsQuotedSafeAndHasBothTimes() {
        L a = new L();
        assertTrue(a.ledger.exportCsv().startsWith("\uFEFF編號,"));
        OpenRequest q = mid("SOLUSDT");
        q.openedAt = 1_798_704_000_000L; // 2026-12-31 08:00 UTC
        q.rewardRisk = 1.0;
        q.note = "=HYPERLINK(\"x\"),\n第二行";
        a.clock.now = q.openedAt + HOUR * 24;
        String id = a.ledger.open(q).id;
        a.ledger.close(id, d("90"), q.openedAt + 17 * HOUR, Trade.ExitReason.STOP_HIT);
        a.ledger.open(later(a.clock.now));
        String csv = a.ledger.exportCsv();
        String[] parts = csv.split("\r\n", -1);
        assertEquals(4, parts.length);
        assertEquals("", parts[3]);
        // -48 − 0.624 − 0.5616 = -49.1856；預計虧 49.248
        assertEquals(id + ",SOLUSDT,MID,SPOT,LONG,2026-12-31 08:00:00,2026-12-31 16:00:00,100,4.8,480,10000,0.5,1,90,90,0,"
                + "2027-01-01 01:00:00,2027-01-01 09:00:00,90,STOP_HIT,-49.1856,-0.9987,REWARD_RISK_LOW,"
                + "\"'=HYPERLINK(\"\"x\"\"),\n第二行\",", parts[1]);
        int columns = parts[0].split(",", -1).length;
        assertEquals(25, columns);
        assertEquals(columns, parts[2].split(",", -1).length);
        assertFalse(parts[2].contains("NaN") || parts[2].contains("null"));
    }

    private static OpenRequest later(long at) {
        OpenRequest q = longTerm("ETHUSDT");
        q.openedAt = at;
        return q;
    }

    @Test
    public void formulaInjectionIsDefused() {
        for (String s : new String[] {"=1", "+1", "-1", "@A1", "\tx", "\rx", "\nx", "  =1", "\u3000=1", "＝1", "＋1", "－1", "＠A"}) {
            assertEquals("'" + s, LedgerCsv.safe(s));
        }
        for (String s : new String[] {"", " ", "a=1", "正常", "'=1"}) assertEquals(s, LedgerCsv.safe(s));
    }

    /** 匯入的檔案不能有未來的時間；差 5 分鐘以內當成時鐘誤差。自己的存檔不受影響。 */
    @Test
    public void importRejectsFutureTimes() {
        L a = new L();
        String stopped = a.ledger.open(mid("SOLUSDT")).id;
        a.ledger.moveStop(stopped, d("80"), T0 + HOUR); // 往不利方向移：同時有止損時間和違規時間
        a.ledger.close(stopped, d("95"), T0 + 2 * HOUR, Trade.ExitReason.MANUAL);
        JSONObject good = new JSONObject(a.ledger.exportJson(null));
        good.put("resets", new JSONArray().put(new JSONObject().put("strategy", "MID").put("at", T0 + 2 * HOUR)
                .put("drawdown", "0.3").put("lossStreak", 1).put("trades", new JSONArray().put(stopped))));
        long[] skews = {Ledger.IMPORT_SKEW_MS, Ledger.IMPORT_SKEW_MS + 1};
        for (long skew : skews) {
            List<Consumer<JSONObject>> edits = List.of(
                    o -> o.getJSONArray("trades").getJSONObject(0).getJSONArray("violations").getJSONObject(0)
                            .put("at", T0 + 3 * HOUR + skew),
                    o -> o.getJSONArray("trades").getJSONObject(0).getJSONArray("stops").getJSONObject(1)
                            .put("at", T0 + 3 * HOUR + skew),
                    o -> o.getJSONArray("trades").getJSONObject(0).put("closedAt", T0 + 3 * HOUR + skew),
                    o -> o.getJSONArray("resets").getJSONObject(0).put("at", T0 + 3 * HOUR + skew));
            for (Consumer<JSONObject> edit : edits) {
                JSONObject o = new JSONObject(good.toString());
                edit.accept(o);
                L b = new L();
                b.clock.now = T0 + 3 * HOUR;
                if (skew == Ledger.IMPORT_SKEW_MS) {
                    assertEquals(1, b.ledger.previewImport(o.toString()).added);
                    assertEquals(1, b.ledger.importJson(o.toString()).added);
                } else {
                    rejects(Code.BAD_TIME, () -> b.ledger.previewImport(o.toString()));
                    rejects(Code.BAD_TIME, () -> b.ledger.importJson(o.toString()));
                    assertTrue(b.ledger.trades().isEmpty());
                }
            }
        }
        // 進場時間（沒有其他時間的長期單）
        L c = new L();
        c.ledger.open(longTerm("BTCUSDT"));
        String text = c.ledger.exportJson(null);
        c.clock.now = T0 - Ledger.IMPORT_SKEW_MS - 1;
        rejects(Code.BAD_TIME, () -> new Ledger(new tw.tradegate.core.Fakes.MemoryKv(), c.clock).importJson(text));
        // 手機時鐘往回調：自己的帳本照樣讀得到，不會被當成壞掉
        assertEquals(1, c.ledger.trades().size());
        assertTrue(c.ledger.brokenBackups().isEmpty());
    }

    @Test
    public void deeplyNestedFileIsRejectedNotFatal() {
        StringBuilder b = new StringBuilder("{\"format\":");
        for (int i = 0; i < 1_000_000; i++) b.append('[');
        rejects(Code.BAD_FILE, () -> new L().ledger.previewImport(b.toString()));
    }
}
