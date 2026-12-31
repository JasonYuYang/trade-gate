package tw.tradegate.core.ledger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static tw.tradegate.core.ledger.L.HOUR;
import static tw.tradegate.core.ledger.L.T0;
import static tw.tradegate.core.ledger.L.d;
import static tw.tradegate.core.ledger.L.kinds;
import static tw.tradegate.core.ledger.L.longTerm;
import static tw.tradegate.core.ledger.L.mid;
import static tw.tradegate.core.ledger.L.rejects;
import static tw.tradegate.core.ledger.L.shortBtc;

import org.junit.Test;

import tw.tradegate.core.Holding;
import tw.tradegate.core.ledger.LedgerException.Code;
import tw.tradegate.core.ledger.Violation.Kind;
import tw.tradegate.rules.Allocator;
import tw.tradegate.rules.Direction;
import tw.tradegate.rules.Filters;
import tw.tradegate.rules.Gate;
import tw.tradegate.rules.Market;
import tw.tradegate.rules.Sizing;
import tw.tradegate.rules.Strategy;

import java.util.List;
import java.util.function.Consumer;

public class LedgerTest {
    private final L l = new L();
    private final Ledger ledger = l.ledger;

    private void openRejects(Code code, Consumer<OpenRequest> change) {
        OpenRequest q = mid("SOLUSDT");
        change.accept(q);
        rejects(code, () -> ledger.open(q));
        assertTrue(ledger.trades().isEmpty());
    }

    private List<Kind> openKinds(Consumer<OpenRequest> change) {
        OpenRequest q = mid("SOLUSDT");
        change.accept(q);
        return kinds(new L().ledger.open(q));
    }

    // ── 開單檢查 ──

    @Test
    public void cleanTradeIsStoredAndSurvivesReopen() {
        Trade t = ledger.open(mid("SOLUSDT"));
        assertTrue(t.violations.isEmpty());
        assertEquals(Market.SPOT, t.market);
        assertEquals(t, new Ledger(l.kv, l.clock).trade(t.id));
    }

    @Test
    public void stopMustBeOnTheLosingSide() {
        openRejects(Code.STOP_WRONG_SIDE, q -> q.stop = d("100"));
        openRejects(Code.STOP_WRONG_SIDE, q -> q.stop = d("100.01"));
        OpenRequest s = shortBtc();
        s.stop = d("100");
        rejects(Code.STOP_WRONG_SIDE, () -> ledger.open(s));
        openRejects(Code.MISSING_FIELD, q -> q.stop = null);
    }

    @Test
    public void numbersAndTimesMustMakeSense() {
        openRejects(Code.BAD_NUMBER, q -> q.entry = d("0"));
        openRejects(Code.BAD_NUMBER, q -> q.qty = d("-1"));
        openRejects(Code.BAD_NUMBER, q -> q.equity = d("0"));
        openRejects(Code.BAD_NUMBER, q -> q.stop = d("-5"));
        openRejects(Code.BAD_NUMBER, q -> q.risk = 0);
        openRejects(Code.BAD_NUMBER, q -> q.risk = Double.NaN);
        openRejects(Code.BAD_NUMBER, q -> q.risk = 1.5);
        openRejects(Code.BAD_NUMBER, q -> q.risk = 1e-300);
        openRejects(Code.BAD_NUMBER, q -> q.qty = d("1e-60"));
        openRejects(Code.BAD_NUMBER, q -> q.qty = d("1e999999999"));
        openRejects(Code.BAD_NUMBER, q -> q.rewardRisk = -1.0);
        openRejects(Code.MISSING_FIELD, q -> q.rewardRisk = null);
        openRejects(Code.MISSING_FIELD, q -> q.symbol = "  ");
        openRejects(Code.MISSING_FIELD, q -> q.strategy = null);
        openRejects(Code.BAD_TIME, q -> q.openedAt = 0);
        openRejects(Code.BAD_TIME, q -> q.openedAt = l.clock.now + 1);
    }

    @Test
    public void onlyAllowedMarkets() {
        openRejects(Code.MARKET_NOT_ALLOWED, q -> {
            q.direction = Direction.SHORT;
            q.stop = d("110");
        });
        openRejects(Code.MARKET_NOT_ALLOWED, q -> q.strategy = Strategy.SHORT);
        openRejects(Code.MARKET_NOT_ALLOWED, q -> q.market = Market.FUTURES);
        OpenRequest spotShort = shortBtc();
        spotShort.market = Market.SPOT;
        rejects(Code.MARKET_NOT_ALLOWED, () -> ledger.open(spotShort));
        OpenRequest altLong = longTerm("SOLUSDT");
        rejects(Code.MARKET_NOT_ALLOWED, () -> ledger.open(altLong));
    }

    @Test
    public void sameCoinCannotBeOpenedTwiceUntilClosed() {
        Trade t = ledger.open(mid("BTCUSDT"));
        rejects(Code.ALREADY_OPEN, () -> ledger.open(mid("btcusdt ")));
        rejects(Code.ALREADY_OPEN, () -> ledger.open(shortBtc()));
        rejects(Code.ALREADY_OPEN, () -> ledger.open(longTerm("BTCUSDT")));
        ledger.close(t.id, d("90"), T0 + HOUR, Trade.ExitReason.STOP_HIT);
        ledger.open(shortBtc());
        assertEquals(2, ledger.trades().size());
    }

    // ── 違規 ──

    @Test
    public void gateBreaches() {
        assertEquals(List.of(Kind.GATE_NO_OPEN), openKinds(q -> q.gate = Gate.Decision.NO_OPEN));
        assertEquals(List.of(Kind.GATE_UNKNOWN), openKinds(q -> q.gate = Gate.Decision.UNKNOWN));
        assertEquals(List.of(Kind.GATE_UNKNOWN), openKinds(q -> q.gate = null));
        assertEquals(List.of(Kind.STOP_PASSED), openKinds(q -> q.allocation = Allocator.Outcome.STOP_PASSED));
        assertEquals(List.of(Kind.QUOTA_FULL), openKinds(q -> q.allocation = Allocator.Outcome.QUOTA_FULL));
        assertEquals(List.of(Kind.INSUFFICIENT_FUNDS),
                openKinds(q -> q.allocation = Allocator.Outcome.INSUFFICIENT_FUNDS));
        assertEquals(List.of(), openKinds(q -> q.allocation = Allocator.Outcome.OPEN));
    }

    @Test
    public void rewardRiskAndChaseBoundaries() {
        assertEquals(List.of(), openKinds(q -> q.rewardRisk = 2.0));
        assertEquals(List.of(), openKinds(q -> q.rewardRisk = 5.0));
        assertEquals(List.of(Kind.REWARD_RISK_LOW), openKinds(q -> q.rewardRisk = 1.99));
        assertEquals(List.of(Kind.REWARD_RISK_HIGH), openKinds(q -> q.rewardRisk = 5.01));
        // 訊號 98、止損 90：最多離 2
        assertEquals(List.of(), openKinds(q -> q.signalClose = d("98")));
        assertEquals(List.of(Kind.CHASE), openKinds(q -> q.signalClose = d("97.9")));
        assertEquals(List.of(), openKinds(q -> q.signalClose = null));
    }

    @Test
    public void riskCapBoundary() {
        assertEquals(List.of(), openKinds(q -> q.risk = 0.02));
        assertTrue(openKinds(q -> q.risk = 0.0201).contains(Kind.RISK_ABOVE_CAP));
        OpenRequest s = shortBtc();
        s.risk = 0.01;
        assertEquals(List.of(), kinds(new L().ledger.open(s)));
        s.risk = 0.0101;
        assertEquals(List.of(Kind.RISK_ABOVE_CAP), kinds(new L().ledger.open(s)));
    }

    @Test
    public void oversizedPositionIsFlaggedAndOccupiesItsRealRisk() {
        assertEquals(List.of(Kind.SIZE_ABOVE_COMPUTED), openKinds(q -> q.qty = d("4.80001")));
        // 沒有帶算出來的數量，也會用風險%抓到：49 × (10 + 0.26) = 502.74，是 5.03%
        OpenRequest q = mid("SOLUSDT");
        q.computedQty = null;
        q.qty = d("49");
        Trade t = ledger.open(q);
        assertEquals(List.of(Kind.RISK_ABOVE_CAP, Kind.TOTAL_RISK_ABOVE_CAP, Kind.SIZE_ABOVE_COMPUTED), kinds(t));
        assertEquals(0.050274, ledger.account(null).openRisk, 1e-12);
        assertEquals(0.005, t.risk, 0);
    }

    @Test
    public void singleNotionalCap() {
        assertEquals(List.of(), openKinds(q -> {
            q.stop = d("99");
            q.risk = 0.02;
            q.qty = q.computedQty = d("50");
        }));
        assertEquals(List.of(Kind.SIZE_ABOVE_COMPUTED), openKinds(q -> {
            q.stop = d("99");
            q.risk = 0.02;
            q.qty = q.computedQty = d("50.01");
        }));
    }

    @Test
    public void halvingIsAppliedToRiskAndIgnoringItIsOversize() {
        OpenRequest q = mid("SOLUSDT");
        q.gate = Gate.Decision.HALF;
        Trade t = ledger.open(q);
        assertEquals(0.0025, t.risk, 0);
        assertEquals(List.of(Kind.SIZE_ABOVE_COMPUTED), kinds(t));
        assertEquals(List.of(), openKinds(x -> {
            x.gate = Gate.Decision.HALF;
            x.qty = x.computedQty = d("2.4");
        }));
    }

    @Test
    public void totalRiskExactlyTwoPercentIsFineAboveIsNot() {
        for (String s : List.of("BTCUSDT", "ETHUSDT", "SOLUSDT", "XRPUSDT")) {
            assertEquals(List.of(), kinds(ledger.open(mid(s))));
        }
        assertEquals(0.02, ledger.account(null).openRisk, 1e-15);
        OpenRequest q = mid("BNBUSDT");
        q.allocation = Allocator.Outcome.QUOTA_FULL;
        assertEquals(List.of(Kind.TOTAL_RISK_ABOVE_CAP), kinds(ledger.open(q)));
    }

    @Test
    public void cashAndFuturesNotionalLimits() {
        OpenRequest a = longTerm("ETHUSDT");
        a.qty = d("99");
        assertEquals(List.of(), kinds(ledger.open(a)));
        assertEquals(List.of(Kind.INSUFFICIENT_FUNDS), kinds(ledger.open(mid("SOLUSDT"))));
        OpenRequest b = longTerm("ETHUSDT");
        b.qty = d("99");
        assertEquals(List.of(Kind.INSUFFICIENT_FUNDS), kinds(ledger.open(b)));

        L other = new L();
        OpenRequest f1 = shortBtc(), f2 = shortBtc();
        f1.stop = f2.stop = d("101");
        f1.risk = f2.risk = 0.01;
        f1.qty = f1.computedQty = d("50");
        f2.symbol = "ETHUSDT";
        f2.qty = f2.computedQty = d("50");
        assertFalse(kinds(other.ledger.open(f1)).contains(Kind.TOTAL_NOTIONAL_ABOVE_CAP));
        assertFalse(kinds(other.ledger.open(f2)).contains(Kind.TOTAL_NOTIONAL_ABOVE_CAP));
        assertEquals(10000, other.ledger.account(null).futuresNotionalUsed, 0);
        L third = new L();
        third.ledger.open(f1);
        f2.qty = d("50.01");
        assertTrue(kinds(third.ledger.open(f2)).contains(Kind.TOTAL_NOTIONAL_ABOVE_CAP));
    }

    /** Sizing 算出來的數量照著開，不該被帳本說成違規。 */
    @Test
    public void whateverSizingComputesIsClean() {
        java.util.Random rnd = new java.util.Random(7);
        for (int i = 0; i < 2000; i++) {
            boolean fut = rnd.nextBoolean();
            OpenRequest q = fut ? shortBtc() : mid("SOLUSDT");
            double entry = Math.pow(10, rnd.nextDouble() * 8 - 3), dist = 0.01 + rnd.nextDouble() * 0.2;
            double stop = fut ? entry * (1 + dist) : entry * (1 - dist);
            Sizing.Input in = new Sizing.Input();
            in.market = fut ? Market.FUTURES : Market.SPOT;
            in.direction = q.direction;
            in.equity = 100 + rnd.nextDouble() * 50000;
            in.risk = 0.001 + rnd.nextDouble() * 0.009;
            in.entry = entry;
            in.stop = stop;
            in.filters = new Filters(d("0.00000001"), d("0.00000001"), d("0.01"));
            Sizing.Result r = Sizing.size(in);
            q.entry = q.signalClose = java.math.BigDecimal.valueOf(entry);
            q.stop = java.math.BigDecimal.valueOf(stop);
            q.equity = java.math.BigDecimal.valueOf(in.equity);
            q.risk = in.risk;
            q.qty = q.computedQty = r.qty;
            Ledger one = new L().ledger;
            Trade t = one.open(q);
            assertEquals(List.of(), kinds(t));
            assertEquals(r.lossAtStop, t.plannedLoss().doubleValue(), r.lossAtStop * 1e-9);
            double cash = (fut ? r.margin : r.notional) + r.notional * in.market.cost() / 2;
            assertEquals(cash, one.account(null).cashUsed, cash * 1e-9);
        }
    }

    // ── 止損 ──

    @Test
    public void movingStopTowardsProfitIsCleanWideningIsFlagged() {
        Trade t = ledger.open(mid("SOLUSDT"));
        t = ledger.moveStop(t.id, d("95"), T0 + HOUR);
        t = ledger.moveStop(t.id, d("105"), T0 + 2 * HOUR);
        assertTrue(t.violations.isEmpty());
        t = ledger.moveStop(t.id, d("104.99"), T0 + 3 * HOUR);
        assertEquals(List.of(new Violation(Kind.STOP_WIDENED, T0 + 3 * HOUR)), t.violations);
        assertEquals(4, t.stops.size());
        assertEquals(d("90"), t.initialStop());
        assertEquals(d("104.99"), t.currentStop());
        assertEquals(104.99, ledger.holdings().get(0).stop, 0);

        Trade s = ledger.open(shortBtc());
        assertTrue(ledger.moveStop(s.id, d("109"), T0 + 1).violations.isEmpty());
        assertEquals(List.of(Kind.STOP_WIDENED), kinds(ledger.moveStop(s.id, d("109.5"), T0 + 2)));
    }

    @Test
    public void stopMoveValidation() {
        Trade t = ledger.open(mid("SOLUSDT"));
        rejects(Code.STOP_UNCHANGED, () -> ledger.moveStop(t.id, d("90.00"), T0 + 1));
        rejects(Code.BAD_NUMBER, () -> ledger.moveStop(t.id, d("0"), T0 + 1));
        rejects(Code.BAD_TIME, () -> ledger.moveStop(t.id, d("91"), T0 - 1));
        rejects(Code.BAD_TIME, () -> ledger.moveStop(t.id, d("91"), l.clock.now + 1));
        rejects(Code.NOT_FOUND, () -> ledger.moveStop("x", d("91"), T0 + 1));
        ledger.close(t.id, d("90"), T0 + 1, Trade.ExitReason.STOP_HIT);
        rejects(Code.ALREADY_CLOSED, () -> ledger.moveStop(t.id, d("91"), T0 + 2));
        Trade lt = ledger.open(longTerm("ETHUSDT"));
        rejects(Code.STOP_NOT_APPLICABLE, () -> ledger.moveStop(lt.id, d("91"), T0 + 2));
        rejects(Code.STOP_NOT_APPLICABLE, () -> ledger.checkStopMoved(lt.id, d("91"), T0 + 2));
    }

    @Test
    public void requiredStopMoveIsJudgedAtTheDeadlineAndOnlyOnce() {
        Trade t = ledger.open(mid("SOLUSDT"));
        long due = T0 + 24 * HOUR;
        assertFalse(ledger.checkStopMoved(t.id, d("90"), due));
        assertTrue(ledger.checkStopMoved(t.id, d("90.01"), due));
        assertFalse(ledger.checkStopMoved(t.id, d("90.01"), due));
        // 事後才移不能抹掉，但下一個期限就沒事
        ledger.moveStop(t.id, d("92"), due + 1);
        assertTrue(ledger.checkStopMoved(t.id, d("92"), due - 1));
        assertFalse(ledger.checkStopMoved(t.id, d("92"), due + 1));
        assertEquals(2, ledger.trade(t.id).violations.size());
        assertFalse("還沒進場", ledger.checkStopMoved(t.id, d("99"), T0 - 1));
        ledger.close(t.id, d("92"), due + HOUR, Trade.ExitReason.STOP_HIT);
        assertFalse("已經出場", ledger.checkStopMoved(t.id, d("99"), due + HOUR));
        rejects(Code.BAD_TIME, () -> ledger.checkStopMoved(t.id, d("99"), l.clock.now + 1));
    }

    // ── 出場 ──

    /** 規格的核對例：0.032 BTC、50,000 → 47,000，預計虧 98.56。 */
    @Test
    public void pnlAndRAreExact() {
        OpenRequest q = shortBtc();
        q.entry = q.signalClose = d("50000");
        q.stop = d("53000");
        q.qty = q.computedQty = d("0.032");
        q.risk = 0.01;
        Trade t = ledger.open(q);
        assertEquals(0, t.plannedLoss().compareTo(d("98.56")));
        assertNull(t.pnl());
        assertNull(t.r());
        // 合約 3 倍：1600 ÷ 3 ＋ 1600 × 0.08%
        assertEquals(1600 / 3.0 + 1.28, ledger.account(1e4).cashUsed, 1e-9);
        t = ledger.close(t.id, d("44000"), T0 + 1, Trade.ExitReason.TARGET);
        // 192 − 1600 × 0.08% − 1408 × 0.08%
        assertEquals(0, t.pnl().compareTo(d("189.5936")));
        assertEquals(189.5936 / 98.56, t.r(), 1e-12);
        assertFalse(t.isOpen());
        assertTrue(ledger.holdings().isEmpty());
        assertEquals(0, ledger.account(1e4).cashUsed, 0);
    }

    @Test
    public void closeValidation() {
        Trade t = ledger.open(mid("SOLUSDT"));
        rejects(Code.BAD_NUMBER, () -> ledger.close(t.id, d("0"), T0 + 1, Trade.ExitReason.MANUAL));
        rejects(Code.BAD_TIME, () -> ledger.close(t.id, d("1"), T0 - 1, Trade.ExitReason.MANUAL));
        rejects(Code.BAD_TIME, () -> ledger.close(t.id, d("1"), l.clock.now + 1, Trade.ExitReason.MANUAL));
        rejects(Code.MISSING_FIELD, () -> ledger.close(t.id, d("1"), T0, null));
        ledger.close(t.id, d("1"), T0, Trade.ExitReason.MANUAL);
        rejects(Code.ALREADY_CLOSED, () -> ledger.close(t.id, d("1"), T0, Trade.ExitReason.MANUAL));
        assertEquals("嗯", ledger.setNote(t.id, "嗯").note);
    }

    // ── 長期與帳戶 ──

    @Test
    public void longTermHasNoStopUsesCashButNoRisk() {
        OpenRequest withStop = longTerm("BTCUSDT");
        withStop.stop = d("90");
        rejects(Code.STOP_NOT_APPLICABLE, () -> ledger.open(withStop));
        ledger.open(longTerm("BTCUSDT"));
        // 分批買進調整占比
        Trade t = ledger.open(longTerm("BTCUSDT"));
        Trade m = ledger.open(mid("SOLUSDT"));
        rejects(Code.ALREADY_OPEN, () -> ledger.open(mid("BTCUSDT")));
        Allocator.Account a = ledger.account(10000.0);
        assertEquals(0.005, a.openRisk, 0);
        assertEquals(2 * 1001.3 + 480 + 0.624, a.cashUsed, 1e-9);
        assertEquals(0, a.futuresNotionalUsed, 0);
        assertEquals(java.util.Set.of("BTCUSDT", "SOLUSDT"), a.heldSymbols);
        assertEquals(10000.0, a.equity, 0);
        Holding h = ledger.holdings().get(0);
        assertTrue(Double.isNaN(h.stop));
        assertEquals(0, h.risk, 0);
        assertEquals(m.id, ledger.holdings().get(2).id);
        t = ledger.close(t.id, d("120"), T0 + 1, Trade.ExitReason.REBALANCE);
        assertNull(t.r());
        // 200 − 1.3 − 1.56
        assertEquals(0, t.pnl().compareTo(d("197.14")));
    }

    // ── 儲存 ──

    @Test
    public void brokenStorageIsKeptAndReported() {
        l.kv.map.put("ledger", "{broken");
        assertEquals(List.of("ledger.broken"), ledger.brokenBackups());
        assertEquals("{broken", ledger.brokenText("ledger.broken"));
        ledger.open(mid("SOLUSDT"));
        assertEquals(List.of("ledger.broken"), ledger.brokenBackups());
        // 再壞一次，第一份備份不能被蓋掉
        l.kv.map.put("ledger", "");
        assertEquals(List.of("ledger.broken", "ledger.broken.2"), ledger.brokenBackups());
        assertEquals("{broken", ledger.brokenText("ledger.broken"));
        assertEquals("", ledger.brokenText("ledger.broken.2"));
        assertNull(ledger.brokenText("ledger"));
    }

    @Test
    public void newerStorageIsNeverTouched() {
        String newer = "{\"format\":\"trade-gate-ledger\",\"version\":3,\"what\":1}";
        l.kv.map.put("ledger", newer);
        rejects(Code.NEWER_VERSION, ledger::holdings);
        rejects(Code.NEWER_VERSION, () -> ledger.open(mid("SOLUSDT")));
        assertEquals(java.util.Map.of("ledger", newer), l.kv.map);
    }

    @Test
    public void failedWriteLeavesTheOldLedger() {
        Trade t = ledger.open(mid("SOLUSDT"));
        boolean[] fail = {false};
        Ledger flaky = new Ledger(new tw.tradegate.core.Kv() {
            @Override
            public String get(String key) {
                return l.kv.get(key);
            }

            @Override
            public void put(String key, String value) {
                if (fail[0]) throw new IllegalStateException("disk full");
                l.kv.put(key, value);
            }
        }, l.clock);
        fail[0] = true;
        try {
            flaky.close(t.id, d("1"), T0, Trade.ExitReason.MANUAL);
            org.junit.Assert.fail();
        } catch (IllegalStateException e) {
            assertTrue(flaky.trade(t.id).isOpen());
        }
        // 備份寫不進去時，壞掉的原文要留在原地
        l.kv.map.put("ledger", "{broken");
        try {
            flaky.trades();
            org.junit.Assert.fail();
        } catch (IllegalStateException e) {
            assertEquals("{broken", l.kv.get("ledger"));
        }
    }

    @Test
    public void twoInstancesDoNotOverwriteEachOther() {
        Ledger other = new Ledger(l.kv, l.clock);
        ledger.trades();
        other.open(mid("SOLUSDT"));
        ledger.open(mid("ETHUSDT"));
        assertEquals(2, other.trades().size());
    }

    @Test
    public void holdingKnowsWhenItsStopWasSet() {
        String id = l.ledger.open(L.mid("SOLUSDT")).id;
        assertEquals(L.T0, l.ledger.holdings().get(0).stopSetAt);
        l.ledger.moveStop(id, L.d("95"), L.T0 + 5 * L.HOUR);
        assertEquals(L.T0 + 5 * L.HOUR, l.ledger.holdings().get(0).stopSetAt);
        assertEquals(L.T0, l.ledger.holdings().get(0).openedAt);
        l.ledger.open(L.longTerm("BTCUSDT"));
        assertEquals(L.T0, l.ledger.holdings().get(1).stopSetAt);
    }

    @Test
    public void previewShowsTheSameViolationsAndSavesNothing() {
        OpenRequest q = L.mid("SOLUSDT");
        q.gate = tw.tradegate.rules.Gate.Decision.NO_OPEN;
        q.rewardRisk = 9.0;
        List<Violation> seen = l.ledger.previewOpen(q).violations;
        assertTrue(l.ledger.trades().isEmpty());
        assertEquals(2, seen.size());
        assertEquals(seen, l.ledger.open(q).violations);
        L.rejects(LedgerException.Code.ALREADY_OPEN, () -> l.ledger.previewOpen(L.mid("SOLUSDT")));
    }

    /** 先被記了「沒有移」，後來才補登較早的出場或止損：那筆違規不是真的，要拿掉。 */
    @Test
    public void backfillingRemovesAFalseStopNotMoved() {
        String a = l.ledger.open(L.mid("SOLUSDT")).id, b = l.ledger.open(L.mid("XRPUSDT")).id;
        long due = L.T0 + 10 * L.HOUR;
        assertTrue(l.ledger.checkStopMoved(a, L.d("95"), due));
        assertTrue(l.ledger.checkStopMoved(b, L.d("95"), due));
        assertTrue(l.ledger.close(a, L.d("90"), due - 1, Trade.ExitReason.STOP_HIT).violations.isEmpty());
        assertEquals(1, l.ledger.moveStop(b, L.d("94"), due + 1).violations.size()); // 期限後才移，不算
        String c = l.ledger.open(L.mid("BNBUSDT")).id;
        assertTrue(l.ledger.checkStopMoved(c, L.d("95"), due));
        assertTrue(l.ledger.moveStop(c, L.d("95"), due - 1).violations.isEmpty());
    }

    @Test
    public void brokenStorageStaysUnconfirmedUntilTheUserSaysSo() {
        assertFalse(l.ledger.lossUnconfirmed());
        l.kv.put(Ledger.KEY, "garbage");
        assertTrue(l.ledger.lossUnconfirmed());
        l.ledger.open(L.mid("SOLUSDT"));
        assertTrue(l.ledger.lossUnconfirmed());
        l.ledger.confirmLoss();
        assertFalse(l.ledger.lossUnconfirmed());
        l.kv.put(Ledger.KEY, "garbage again");
        assertTrue(l.ledger.lossUnconfirmed());
        assertEquals(2, l.ledger.brokenBackups().size());
    }
}
