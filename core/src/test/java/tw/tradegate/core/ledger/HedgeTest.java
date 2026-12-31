package tw.tradegate.core.ledger;

import static org.junit.Assert.*;

import static tw.tradegate.core.ledger.HedgeLedgerTest.edit;

import org.junit.Test;

import java.math.BigDecimal;
import java.util.List;

/** 避險空單的算法。數字用手算或另外的 Python 算過。 */
public class HedgeTest {
    static Hedge hedge(Hedge.Kind kind, String entry, String size, String margin) {
        Hedge.Fields f = new Hedge.Fields();
        f.id = kind + entry + size + margin;
        f.symbol = "BTCUSDT";
        f.kind = kind;
        f.entry = new BigDecimal(entry);
        f.size = new BigDecimal(size);
        f.face = kind == Hedge.Kind.COIN ? Hedge.face(f.symbol) : null;
        f.margin = new BigDecimal(margin);
        f.costRate = BigDecimal.ZERO; // 先不算成本，公式才對得起來
        f.openedAt = 1;
        return new Hedge(f);
    }

    private static double pnl(Hedge h, String price) {
        return h.pnlAt(new BigDecimal(price)).doubleValue();
    }

    @Test
    public void coinMarginedProfitIsInCoins() {
        // 300 張 × 100 美元 = 30,000 美元，進場 60,000 → 抵 0.5 顆
        Hedge h = hedge(Hedge.Kind.COIN, "60000", "300", "0.5");
        assertEquals(0.5, h.coins().doubleValue(), 1e-12);
        assertEquals(30_000 / 54_000.0 - 0.5, pnl(h, "54000"), 1e-12); // 0.0556 顆
        assertEquals(3000, h.usdt(h.pnlAt(new BigDecimal("54000")), new BigDecimal("54000")).doubleValue(), 1e-6);
        assertEquals(30_000 / 90_000.0 - 0.5, pnl(h, "90000"), 1e-12);
    }

    @Test
    public void usdtMarginedProfitIsLinear() {
        Hedge h = hedge(Hedge.Kind.USDT, "60000", "0.5", "10000");
        assertEquals(3000, pnl(h, "54000"), 1e-9);
        assertEquals(-3000, pnl(h, "66000"), 1e-9);
    }

    @Test
    public void liquidationEstimates() {
        assertNull("押滿 1 倍的幣，漲多少都不會強平", hedge(Hedge.Kind.COIN, "60000", "300", "0.5").liquidation());
        assertEquals(74_625, hedge(Hedge.Kind.COIN, "60000", "600", "0.2").liquidation().doubleValue(), 0.01);
        assertEquals(71_641.79, hedge(Hedge.Kind.USDT, "60000", "1", "12000").liquidation().doubleValue(), 0.01);
        // 兩筆同種合約是同一個倉位：分開看是「不會強平」和 66,333，都不對
        assertEquals(132_666.67, Hedge.liquidation(List.of(hedge(Hedge.Kind.COIN, "60000", "300", "0.5"),
                hedge(Hedge.Kind.COIN, "60000", "300", "0.05"))).doubleValue(), 0.01);
    }

    /** 過了強平價，最多賠掉保證金；不能繼續照公式算，看起來像還鎖著。 */
    @Test
    public void lossStopsAtTheMargin() {
        assertEquals(-0.2, pnl(hedge(Hedge.Kind.COIN, "60000", "600", "0.2"), "120000"), 1e-12);
        assertEquals(-12_000, pnl(hedge(Hedge.Kind.USDT, "60000", "1", "12000"), "78000"), 1e-9);
    }

    @Test
    public void costAndFundingAreInTheSameUnitAsTheMargin() {
        Hedge.Fields f = hedge(Hedge.Kind.COIN, "60000", "600", "1").edit();
        f.costRate = new BigDecimal("0.0016");
        f.funding = new BigDecimal("-0.01");
        // 進場 1 顆、出場 1.5 顆，各付 0.08%
        assertEquals(0.5 - 0.0008 * 2.5 - 0.01, pnl(new Hedge(f), "40000"), 1e-12);
    }
}
