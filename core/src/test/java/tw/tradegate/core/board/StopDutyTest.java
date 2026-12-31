package tw.tradegate.core.board;

import static org.junit.Assert.*;

import org.junit.Before;
import org.junit.Test;

import tw.tradegate.core.ledger.Ledger;
import tw.tradegate.core.ledger.OpenRequest;
import tw.tradegate.core.ledger.StopDuty;
import tw.tradegate.core.ledger.Trade;
import tw.tradegate.core.ledger.Violation;
import tw.tradegate.rules.Direction;
import tw.tradegate.rules.Gate;
import tw.tradegate.rules.RuleConfig;
import tw.tradegate.rules.Strategy;

import java.math.BigDecimal;

/** 該移止損沒移：真的叫過使用者移，而且期限過了，才記。 */
public class StopDutyTest {
    static final long NOW = BoardTest.NOW, DAY = RuleConfig.DAY_MS, HOUR = RuleConfig.HOUR_MS;
    /** 看板說「移到 X」之後的下一次日線收盤。 */
    static final long DUE = Math.floorDiv(NOW, DAY) * DAY + DAY;

    final BoardTest t = new BoardTest();
    Ledger ledger;
    StopDuty duty;

    @Before
    public void setUp() {
        t.setUp();
        ledger = new Ledger(t.kv, t.clock);
        duty = new StopDuty(t.kv, t.clock, ledger);
        t.up.add("SOLUSDT");
        t.price(103, "SOLUSDT");
    }

    private Trade open(long at) {
        OpenRequest q = new OpenRequest();
        q.symbol = "SOLUSDT";
        q.strategy = Strategy.MID;
        q.direction = Direction.LONG;
        q.entry = new BigDecimal("98");
        q.stop = new BigDecimal("90");
        q.qty = new BigDecimal("1");
        q.equity = new BigDecimal("10000");
        q.risk = 0.005;
        q.rewardRisk = 3.0;
        q.gate = Gate.Decision.OPEN;
        q.openedAt = at;
        return ledger.open(q);
    }

    private Board board() {
        return t.board(new Board.Book(ledger.holdings(), ledger.account(10_000.0), tw.tradegate.rules.DrawdownLines.Level.NORMAL,
                tw.tradegate.rules.DrawdownLines.Level.NORMAL, tw.tradegate.rules.DrawdownLines.Level.NORMAL), "SOLUSDT");
    }

    private StopAdvice advice(Board b) {
        return b.rows.get(0).stops.get(0);
    }

    private int marks(String id) {
        int n = 0;
        for (Violation v : ledger.trade(id).violations) if (v.kind == Violation.Kind.STOP_NOT_MOVED) n++;
        return n;
    }

    @Test
    public void notMovingByTheNextCloseIsMarkedOnce() {
        String id = open(NOW - 2 * DAY).id;
        Board b = board();
        assertEquals(StopAdvice.Action.MOVE, advice(b).action);
        assertEquals(Long.valueOf(DUE), StopDuty.dueAt(b.rows.get(0), advice(b)));
        duty.sync(b);
        assertEquals("期限還沒到", 0, marks(id));
        t.clock.now = DUE + 60_000;
        for (int i = 0; i < 3; i++) duty.sync(board());
        assertEquals(1, marks(id));
        assertEquals(DUE, ledger.trade(id).violations.get(0).at);
    }

    @Test
    public void movingToTheShownPriceIsEnough() {
        String id = open(NOW - 2 * DAY).id;
        Board b = board();
        duty.sync(b);
        t.clock.now += HOUR;
        // 照畫面上四捨五入的數字移
        ledger.moveStop(id, new BigDecimal(Words.price(advice(b).to)), t.clock.now);
        assertEquals(StopAdvice.Action.KEEP, advice(board()).action);
        t.clock.now = DUE + 60_000;
        duty.sync(board());
        assertEquals(0, marks(id));
    }

    @Test
    public void staleOrLateDataNeverBlamesTheUser() {
        String id = open(NOW - 3 * DAY).id;
        // 整整一天沒開機：今天才第一次叫他移，昨天沒說過就不算
        duty.sync(board());
        assertEquals(0, marks(id));
        // 資料是舊的：看板不會說移，也就沒有新的期限
        t.clock.now = DUE + 10 * DAY;
        t.fake.hook = url -> { throw new java.io.IOException("offline"); };
        Board stale = board();
        assertEquals(StopAdvice.Action.NO_DATA, advice(stale).action);
        duty.sync(stale);
        t.clock.now += 5 * DAY;
        duty.sync(board());
        assertEquals("只有真的說過的那一次", 1, marks(id));
    }

    @Test
    public void toldTooLateDoesNotCount() {
        String id = open(NOW - 2 * DAY).id;
        t.clock.now = DUE - HOUR + 1;
        Board b = board();
        assertEquals(StopAdvice.Action.MOVE, advice(b).action);
        duty.sync(b);
        t.clock.now = DUE + 60_000;
        duty.sync(board());
        assertEquals(0, marks(id));
    }

    @Test
    public void backfilledMoveIsCheckedAgain() {
        String id = open(NOW - 2 * DAY).id;
        double to = advice(board()).to;
        duty.sync(board());
        t.clock.now = DUE + 60_000;
        duty.sync(board());
        assertEquals(1, marks(id));
        ledger.moveStop(id, new BigDecimal("91"), DUE - 2 * HOUR); // 補登，但移得不夠
        duty.sync(board());
        assertEquals(1, marks(id));
        ledger.moveStop(id, BigDecimal.valueOf(to), DUE - HOUR);
        duty.sync(board());
        assertEquals(0, marks(id));
    }

    @Test
    public void closedBeforeTheDeadlineIsFine() {
        String id = open(NOW - 2 * DAY).id;
        duty.sync(board());
        t.clock.now += HOUR;
        ledger.close(id, new BigDecimal("99"), t.clock.now, Trade.ExitReason.MANUAL);
        t.clock.now = DUE + 60_000;
        duty.sync(board());
        assertEquals(0, marks(id));
    }

    @Test
    public void brokenDutyFileIsIgnored() {
        String id = open(NOW - 2 * DAY).id;
        t.kv.put("ledger.duty", "[{\"id\":1}]");
        duty.sync(board());
        t.clock.now = DUE + 60_000;
        duty.sync(board());
        assertEquals(1, marks(id));
    }
}
