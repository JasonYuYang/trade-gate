package tw.tradegate.rules;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 同一天有好幾個訊號時，照觀察清單的順序分配風險額度、現金和合約名目。
 *
 * - 每筆占用的風險是「進場時的風險%（減半後）」，直到出場為止都不變，不因為止損移動而減少。
 * - 只有真的下得了的才占額度；資金不足跳過的不占。
 * - 風險額度一旦有一筆放不下，後面的都不開，就算後面的風險比較小也不插隊。
 * - 同一個幣已經有持倉（或這次已經分到），不再開第二筆。只有長期現貨的幣，做空不受這條限制。
 */
public final class Allocator {
    private Allocator() {}

    public enum Outcome { OPEN, ALREADY_HELD, QUOTA_FULL, INSUFFICIENT_FUNDS,
        /** 現價已經越過止損，這個訊號不能用了。 */
        STOP_PASSED }

    public static final class Account {
        /** 總資金；使用者還沒填是 null，這時只分配風險額度，不算倉位。 */
        public Double equity;
        /** 中、短期持倉的風險合計（現貨加合約），以進場時的風險% 相加。 */
        public double openRisk;
        public double cashUsed, futuresNotionalUsed;
        /** 有任何未結束部位的幣，含長期和避險。 */
        public Set<String> heldSymbols = new HashSet<>();
        /** 上面那些裡，手上只有長期現貨（和抵得掉的避險）、所以照訊號做空還可以開的。 */
        public Set<String> shortAllowed = new HashSet<>();
    }

    public static final class Candidate {
        public String symbol;
        public Strategy strategy;
        public Market market;
        public Direction direction;
        /** 減半後的風險%。 */
        public double risk;
        /** 進場價；合約價格未取得是 null，這時不算倉位。 */
        public Double entry;
        public double stop;
        /** 下單限制；未取得是 null，這時不算倉位。 */
        public Filters filters;
    }

    public static final class Slot {
        public final Candidate candidate;
        public final Outcome outcome;
        /** 算得出來才有；INSUFFICIENT_FUNDS 時裡面有 requiredCapital。 */
        public final Sizing.Result size;

        Slot(Candidate candidate, Outcome outcome, Sizing.Result size) {
            this.candidate = candidate;
            this.outcome = outcome;
            this.size = size;
        }
    }

    /** @param candidates 已經通過訊號與減半條件的，照觀察清單順序（同一個幣中期在前） */
    public static List<Slot> allocate(Account acc, List<Candidate> candidates) {
        List<Slot> out = new ArrayList<>();
        double risk = acc.openRisk, cash = acc.cashUsed, notional = acc.futuresNotionalUsed;
        Set<String> given = new HashSet<>();
        boolean full = false;
        for (Candidate c : candidates) {
            boolean held = acc.heldSymbols.contains(c.symbol)
                    && !(c.direction == Direction.SHORT && acc.shortAllowed.contains(c.symbol));
            if (held || given.contains(c.symbol)) {
                out.add(new Slot(c, Outcome.ALREADY_HELD, null));
                continue;
            }
            if (c.entry != null && MidTerm.stopAlreadyPassed(c.direction, c.stop, c.entry)) {
                out.add(new Slot(c, Outcome.STOP_PASSED, null));
                continue;
            }
            Sizing.Result size = null;
            if (acc.equity != null && c.entry != null && c.filters != null) {
                Sizing.Input in = new Sizing.Input();
                in.market = c.market;
                in.direction = c.direction;
                in.equity = acc.equity;
                in.risk = c.risk;
                in.entry = c.entry;
                in.stop = c.stop;
                in.cashUsed = cash;
                in.futuresNotionalUsed = notional;
                in.filters = c.filters;
                size = Sizing.size(in);
                if (size.tooSmall) {
                    out.add(new Slot(c, Outcome.INSUFFICIENT_FUNDS, size));
                    continue;
                }
            }
            if (full || risk + c.risk > RuleConfig.TOTAL_RISK_CAP + 1e-12) {
                full = true;
                out.add(new Slot(c, Outcome.QUOTA_FULL, size));
                continue;
            }
            risk += c.risk;
            given.add(c.symbol);
            if (size != null) {
                double fee = size.notional * c.market.cost() / 2;
                cash += (c.market == Market.SPOT ? size.notional : size.margin) + fee;
                if (c.market == Market.FUTURES) notional += size.notional;
            }
            out.add(new Slot(c, Outcome.OPEN, size));
        }
        return out;
    }
}
