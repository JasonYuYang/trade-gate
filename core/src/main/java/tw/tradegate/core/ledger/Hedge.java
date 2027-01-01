package tw.tradegate.core.ledger;

import tw.tradegate.rules.RuleConfig;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;

/**
 * 一筆避險空單，不可變；改動由 Ledger 產生新的一筆。規格在 docs/hedge.md。
 *
 * 和 Trade 分開：避險不看訊號、不占風險額度、不進勝率和停手線，混在一起遲早會有一處忘了排除。
 * 幣本位的賺賠以「顆」計，和 USDT 本位的算法不同，不能互相代替。
 */
public final class Hedge {
    public enum Kind {
        /** 用 USDT 當保證金，數量是幾顆幣。 */
        USDT,
        /** 用幣當保證金，數量是幾張，一張是固定的美元面額。 */
        COIN
    }

    static final class Fields {
        String id, symbol, note = "", from;
        Kind kind;
        BigDecimal entry, size, face, margin, costRate, closeAbove, funding = BigDecimal.ZERO, exit;
        long openedAt;
        Long closedAt, addedAt, checkedAt;
        boolean liquidated, beyondSpot;
    }

    public final String id, symbol, note;
    /** 只平一部分時，從哪一筆分出來的；不是就是 null。 */
    final String from;
    public final Kind kind;
    public final BigDecimal entry;
    /** USDT 本位是顆數，幣本位是張數。 */
    public final BigDecimal size;
    /** 一張幾美元；USDT 本位是 null。存進每一筆，以後交易所改了面額，舊的也不會變。 */
    public final BigDecimal face;
    /** 逐倉保證金：USDT 本位是 USDT，幣本位是顆數。 */
    public final BigDecimal margin;
    public final BigDecimal costRate;
    /** 漲到多少就收掉；沒填是 null。 */
    public final BigDecimal closeAbove;
    /** 到目前為止的資金費，收到是正、付出是負；單位和 margin 一樣。 */
    public final BigDecimal funding;
    public final long openedAt;
    /** 最後一次加開的時間；沒加開過是 null。 */
    final Long addedAt;
    /** 存「修改」時 K 棒看到哪個時間為止：那之前碰過的價格，使用者已經確認過；沒有是 null。 */
    final Long checkedAt;
    /** 還沒平倉時都是 null。 */
    public final BigDecimal exit;
    public final Long closedAt;
    /** 是被交易所強平的，賠掉整筆保證金。 */
    public final boolean liquidated;
    /** 開的時候就超過現貨：那部分不是避險。永久留著。 */
    public final boolean beyondSpot;

    Hedge(Fields f) {
        id = f.id;
        symbol = f.symbol;
        note = f.note;
        from = f.from;
        kind = f.kind;
        entry = f.entry;
        size = f.size;
        face = f.face;
        margin = f.margin;
        costRate = f.costRate;
        closeAbove = f.closeAbove;
        funding = f.funding;
        openedAt = f.openedAt;
        addedAt = f.addedAt;
        checkedAt = f.checkedAt;
        exit = f.exit;
        closedAt = f.closedAt;
        liquidated = f.liquidated;
        beyondSpot = f.beyondSpot;
    }

    Fields edit() {
        Fields f = new Fields();
        f.id = id;
        f.symbol = symbol;
        f.note = note;
        f.from = from;
        f.kind = kind;
        f.entry = entry;
        f.size = size;
        f.face = face;
        f.margin = margin;
        f.costRate = costRate;
        f.closeAbove = closeAbove;
        f.funding = funding;
        f.openedAt = openedAt;
        f.addedAt = addedAt;
        f.checkedAt = checkedAt;
        f.exit = exit;
        f.closedAt = closedAt;
        f.liquidated = liquidated;
        f.beyondSpot = beyondSpot;
        return f;
    }

    /** 一張幾美元。只有這兩個幣能避險。 */
    public static BigDecimal face(String symbol) {
        return BigDecimal.valueOf(symbol.equals("BTCUSDT") ? 100 : 10);
    }

    /** 是不是從另一筆分出來的（只平了一部分）。 */
    public boolean from() {
        return from != null;
    }

    /** 從什麼時候開始，碰過的高點才算數：之前的不是這個倉位的，或使用者已經確認過還在。 */
    long watchedSince() {
        long t = Math.max(openedAt, addedAt == null ? 0 : addedAt);
        return Math.max(t, checkedAt == null ? 0 : checkedAt);
    }

    public boolean isOpen() {
        return exit == null;
    }

    /** 名目，美元。 */
    BigDecimal notional() {
        return kind == Kind.COIN ? size.multiply(face) : size.multiply(entry);
    }

    /**
     * 抵掉幾顆現貨。幣本位用進場價換算就對，之後價格怎麼變都一樣：
     * 空單的顆數變了多少，賺賠的顆數就反方向變多少。
     */
    public BigDecimal coins() {
        return kind == Kind.COIN ? notional().divide(entry, Decimals.MC) : size;
    }

    /** 估計的強平價；不會強平是 null。 */
    public BigDecimal liquidation() {
        return liquidation(List.of(this));
    }

    /** 同一個幣、同一種合約在交易所是同一個倉位，強平價要合起來算。 */
    public static BigDecimal liquidation(Collection<Hedge> same) {
        BigDecimal usd = BigDecimal.ZERO, coins = BigDecimal.ZERO, margin = BigDecimal.ZERO;
        Kind kind = null;
        for (Hedge h : same) {
            if (kind != null && kind != h.kind) throw new IllegalArgumentException("two kinds of contract");
            kind = h.kind;
            usd = usd.add(h.notional());
            coins = coins.add(h.coins());
            margin = margin.add(h.margin);
        }
        if (kind == null) return null;
        if (kind == Kind.USDT) return usdtLiquidation(usd, margin, coins);
        BigDecimal keep = BigDecimal.valueOf(RuleConfig.MAINT_MARGIN_ESTIMATE);
        BigDecimal left = coins.subtract(margin);
        return left.signum() <= 0 ? null : usd.multiply(BigDecimal.ONE.subtract(keep)).divide(left, Decimals.MC);
    }

    static BigDecimal usdtLiquidation(BigDecimal usd, BigDecimal margin, BigDecimal coins) {
        return usd.add(margin).divide(coins.multiply(BigDecimal.ONE.add(BigDecimal.valueOf(RuleConfig.MAINT_MARGIN_ESTIMATE))), Decimals.MC);
    }

    /** 以 price 平倉的賺賠，含進出成本和資金費；單位和 margin 一樣。到了強平價就是賠掉整筆保證金。 */
    public BigDecimal pnlAt(BigDecimal price) {
        BigDecimal liq = liquidation();
        return pnl(price, liq != null && price.compareTo(liq) >= 0);
    }

    /** dead 由呼叫的人決定：同一個倉位的幾筆要一起看，不能各看各的強平價。 */
    BigDecimal pnl(BigDecimal price, boolean dead) {
        BigDecimal half = costRate.multiply(new BigDecimal("0.5"));
        BigDecimal in = kind == Kind.COIN ? coins() : notional(), out, move;
        if (kind == Kind.COIN) {
            out = notional().divide(price, Decimals.MC);
            move = out.subtract(in);
        } else {
            out = size.multiply(price);
            move = in.subtract(out);
        }
        BigDecimal result = dead ? margin.negate() : move.subtract(out.multiply(half));
        return result.subtract(in.multiply(half)).add(funding);
    }

    /** 已平倉的賺賠；還沒平倉是 null。 */
    public BigDecimal pnl() {
        return exit == null ? null : pnl(exit, liquidated);
    }

    /** 把 margin 單位的數字換成 USDT。 */
    public BigDecimal usdt(BigDecimal amount, BigDecimal price) {
        return kind == Kind.COIN ? amount.multiply(price) : amount;
    }

    /** 占用多少 USDT；押幣的不占。 */
    BigDecimal cashUsed() {
        return kind == Kind.COIN ? BigDecimal.ZERO : margin.add(notional().multiply(costRate).multiply(new BigDecimal("0.5")));
    }

    /** 不比 checkedAt：只差有沒有確認過，還是同一筆。 */
    private List<Object> all() {
        return Arrays.asList(id, symbol, note, kind, entry, size, face, margin, costRate, closeAbove, funding, openedAt,
                exit, closedAt, liquidated, beyondSpot, from, addedAt);
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof Hedge && ((Hedge) o).all().equals(all());
    }

    @Override
    public int hashCode() {
        return all().hashCode();
    }
}
