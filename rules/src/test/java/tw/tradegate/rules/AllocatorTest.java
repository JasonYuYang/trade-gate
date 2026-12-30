package tw.tradegate.rules;

import static org.junit.Assert.*;

import java.util.ArrayList;
import java.util.List;

import org.junit.Test;

public class AllocatorTest {
    private static Allocator.Candidate spot(String symbol, double risk) {
        Allocator.Candidate c = new Allocator.Candidate();
        c.symbol = symbol;
        c.strategy = Strategy.MID;
        c.market = Market.SPOT;
        c.direction = Direction.LONG;
        c.risk = risk;
        c.entry = 100.0;
        c.stop = 95;
        c.filters = SizingTest.f("0.001", "0.001", "5");
        return c;
    }

    private static Allocator.Account account(double equity) {
        Allocator.Account a = new Allocator.Account();
        a.equity = equity;
        return a;
    }

    private static String outcomes(List<Allocator.Slot> slots) {
        StringBuilder sb = new StringBuilder();
        for (Allocator.Slot s : slots) sb.append(s.candidate.symbol).append(':').append(s.outcome).append(' ');
        return sb.toString().trim();
    }

    private static List<Allocator.Candidate> coins(double risk, String... names) {
        List<Allocator.Candidate> out = new ArrayList<>();
        for (String n : names) out.add(spot(n, risk));
        return out;
    }

    /** 每筆 0.5% 最多同時 4 筆，照清單順序。 */
    @Test
    public void fourAtHalfPercentInListOrder() {
        assertEquals("A:OPEN B:OPEN C:OPEN D:OPEN E:QUOTA_FULL",
                outcomes(Allocator.allocate(account(10_000), coins(0.005, "A", "B", "C", "D", "E"))));
        // 排序後優先順序跟著變
        assertEquals("E:OPEN D:OPEN C:OPEN B:OPEN A:QUOTA_FULL",
                outcomes(Allocator.allocate(account(10_000), coins(0.005, "E", "D", "C", "B", "A"))));
    }

    @Test
    public void openPositionsUseQuotaAndExactTwoPercentIsAllowed() {
        Allocator.Account a = account(10_000);
        a.openRisk = 0.015;
        assertEquals("A:OPEN B:QUOTA_FULL", outcomes(Allocator.allocate(a, coins(0.005, "A", "B"))));
    }

    /** 放不下之後，後面風險比較小的也不插隊。 */
    @Test
    public void smallerLaterSignalDoesNotJumpTheQueue() {
        Allocator.Account a = account(10_000);
        a.openRisk = 0.0175;
        List<Allocator.Candidate> c = new ArrayList<>(coins(0.005, "A"));
        c.add(spot("B", 0.0025));
        assertEquals("A:QUOTA_FULL B:QUOTA_FULL", outcomes(Allocator.allocate(a, c)));
    }

    @Test
    public void sameCoinIsNotOpenedTwice() {
        Allocator.Account a = account(10_000);
        a.heldSymbols.add("A");
        assertEquals("A:ALREADY_HELD B:OPEN B:ALREADY_HELD",
                outcomes(Allocator.allocate(a, coins(0.005, "A", "B", "B"))));
    }

    /** 資金不足跳過的不占風險額度。 */
    @Test
    public void insufficientFundsDoesNotUseQuota() {
        List<Allocator.Candidate> c = coins(0.005, "BIG", "A", "B", "C", "D");
        c.get(0).filters = SizingTest.f("0.001", "0.001", "5000");
        List<Allocator.Slot> r = Allocator.allocate(account(1_000), c);
        assertEquals("BIG:INSUFFICIENT_FUNDS A:OPEN B:OPEN C:OPEN D:OPEN", outcomes(r));
        assertTrue(r.get(0).size.requiredCapital > 1_000);
    }

    /** 現金也照順序扣：前面用掉的，後面不能再用一次。 */
    @Test
    public void cashIsSharedAcrossSignals() {
        List<Allocator.Candidate> c = coins(0.005, "A", "B", "C", "D");
        for (Allocator.Candidate x : c) x.stop = 99; // d = 1%：每筆想要約 40% 的資金
        List<Allocator.Slot> r = Allocator.allocate(account(300), c);
        double spent = 0;
        for (Allocator.Slot s : r) {
            if (s.outcome == Allocator.Outcome.OPEN) spent += s.size.notional * (1 + RuleConfig.SPOT_COST / 2);
        }
        assertTrue(spent <= 300);
        assertTrue(r.get(2).size.notional < r.get(0).size.notional);
        assertEquals("A:OPEN B:OPEN C:OPEN D:INSUFFICIENT_FUNDS", outcomes(r));
    }

    /** 還沒填總資金、或合約價格未取得：只分配風險額度，不算倉位。 */
    @Test
    public void withoutEquityOrPriceOnlyRiskIsAllocated() {
        List<Allocator.Slot> r = Allocator.allocate(new Allocator.Account(), coins(0.01, "A", "B", "C"));
        assertEquals("A:OPEN B:OPEN C:QUOTA_FULL", outcomes(r));
        assertNull(r.get(0).size);
        List<Allocator.Candidate> c = coins(0.005, "A");
        c.get(0).entry = null;
        r = Allocator.allocate(account(1_000), c);
        assertEquals("A:OPEN", outcomes(r));
        assertNull(r.get(0).size);
    }

    @Test
    public void priceBeyondStopIsNotOpened() {
        List<Allocator.Candidate> c = coins(0.005, "A");
        c.get(0).entry = 94.0;
        assertEquals("A:STOP_PASSED", outcomes(Allocator.allocate(account(1_000), c)));
    }
}
