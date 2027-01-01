package tw.tradegate.core.ledger;

import tw.tradegate.rules.DrawdownLines;
import tw.tradegate.rules.Strategy;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 一個策略（或全部）的成績。
 *
 * 回撤的定義：每筆的報酬 = 賺賠（含成本）÷ 進場時總資金。從 1 開始，照出場時間把 (1 + 報酬) 連乘，
 * 得到只屬於這個策略的權益曲線；回撤 = 1 − 目前 ÷ 之前最高（起點也算）。
 * 只看已出場的單，未實現的賺賠不算。入金、出金和別的策略不會影響它。
 *
 * 連虧的定義：剛好 0 的單不算虧，也不算賺，所以不增加也不歸零。
 * 歸零的話，連虧中間夾一筆打平就能躲過停手線；算成虧又會誇大。
 */
public final class Stats {
    /** null 表示全部策略合計。 */
    public final Strategy strategy;
    /** 已出場、未出場的筆數。 */
    public final int count, open;
    public final int wins, losses, breakevens;
    /** 賺錢的筆數 ÷ 已出場筆數（打平也在分母）；沒有已出場的單是 null。 */
    public final Double winRate;
    /** R 的合計與平均，不含長期（長期沒有止損，沒有 R）；沒有就是 null。 */
    public final Double totalR, averageR;
    public final BigDecimal pnl;
    /** 自己長抱、已經賣掉的：不算在上面任何一個數字裡，另外列才不會看不到。 */
    public final int ownCount;
    public final BigDecimal ownPnl;
    /** 目前的回撤和連虧，從上次確認停手之後起算；停手線用這兩個。 */
    public final double drawdown;
    public final int lossStreak;
    /** 整段歷史最大的，確認停手也不會歸零。 */
    public final double maxDrawdown;
    public final int maxLossStreak;
    /** 違規次數，以及有違規的單數；包含還沒出場的。 */
    public final int violations, violatedTrades;
    /**
     * 停手線狀態；合計沒有停手線，是 null。
     * 一旦碰到停手線就停在 STOP，之後的單賺回來也不會自己解除，要使用者確認。
     */
    public final DrawdownLines.Level level;
    /** 是哪一筆出場時碰到停手線（那筆的出場時間）；沒有停手是 null。 */
    public final Long haltedAt;
    /** 中期用的是不是嚴的那組門檻。 */
    public final boolean strict;

    private static final Comparator<Trade> BY_EXIT = Comparator.comparingLong((Trade t) -> t.closedAt)
            .thenComparingLong(t -> t.openedAt).thenComparing(t -> t.id);

    /** 沿著已出場的單走一遍。 */
    private static final class Walk {
        BigDecimal curve = BigDecimal.ONE, peak = BigDecimal.ONE;
        double drawdown, maxDrawdown;
        int streak, maxStreak;

        void add(Trade t) {
            BigDecimal pnl = t.pnl();
            BigDecimal ret = pnl.divide(t.equity, Decimals.MC);
            // 賠超過全部資金時停在 0，不讓曲線變負再「負負得正」
            curve = curve.multiply(BigDecimal.ONE.add(ret), Decimals.MC).max(BigDecimal.ZERO);
            peak = peak.max(curve);
            drawdown = BigDecimal.ONE.subtract(curve.divide(peak, Decimals.MC)).doubleValue();
            maxDrawdown = Math.max(maxDrawdown, drawdown);
            if (pnl.signum() < 0) streak++;
            else if (pnl.signum() > 0) streak = 0;
            maxStreak = Math.max(maxStreak, streak);
        }
    }

    static Set<String> acknowledged(List<HaltReset> resets) {
        Set<String> out = new HashSet<>();
        for (HaltReset r : resets) out.addAll(r.tradeIds);
        return out;
    }

    /**
     * @param s         null 表示全部
     * @param watchlist 現在的觀察清單
     * @param risk      使用者設定的單筆風險，減半之前
     */
    Stats(Strategy s, List<Trade> trades, List<HaltReset> resets, Collection<String> watchlist, double risk) {
        strategy = s;
        strict = s == Strategy.MID && DrawdownLines.strictMid(watchlist, risk);
        List<Trade> closed = new ArrayList<>();
        int kept = 0;
        BigDecimal keptPnl = BigDecimal.ZERO;
        int openCount = 0, marks = 0, marked = 0;
        for (Trade t : trades) {
            if (s != null && t.strategy != s) continue;
            marks += t.violations.size();
            if (!t.violations.isEmpty()) marked++;
            if (t.isOpen()) openCount++;
            else if (t.own && t.exitReason != Trade.ExitReason.HEDGE_LOSS) {
                // 沒照規則買賣，算進來會誤觸規則的停手線
                kept++;
                keptPnl = keptPnl.add(t.pnl());
            }
            // 幣本位避險虧的幣是避險的結果，不是長期的一次買賣；算進來會誤觸停手線
            else if (t.exitReason != Trade.ExitReason.HEDGE_LOSS) closed.add(t);
        }
        closed.sort(BY_EXIT);
        Set<String> seen = s == null ? new HashSet<>() : acknowledged(resets);
        Walk all = new Walk(), now = new Walk();
        DrawdownLines.Level lv = s == null ? null : DrawdownLines.Level.NORMAL;
        Long halted = null;
        BigDecimal sum = BigDecimal.ZERO;
        double rSum = 0;
        int w = 0, l = 0, rCount = 0;
        for (Trade t : closed) {
            BigDecimal p = t.pnl();
            sum = sum.add(p);
            if (p.signum() > 0) w++;
            else if (p.signum() < 0) l++;
            Double r = t.r();
            if (r != null) {
                rSum += r;
                rCount++;
            }
            all.add(t);
            if (seen.contains(t.id)) continue;
            now.add(t);
            if (s != null && halted == null) {
                lv = DrawdownLines.level(s, now.drawdown, now.streak, strict);
                if (lv == DrawdownLines.Level.STOP) halted = t.closedAt;
            }
        }
        ownCount = kept;
        ownPnl = keptPnl;
        count = closed.size();
        open = openCount;
        wins = w;
        losses = l;
        breakevens = count - w - l;
        winRate = count == 0 ? null : (double) w / count;
        totalR = rCount == 0 ? null : (Double) rSum;
        averageR = rCount == 0 ? null : (Double) (rSum / rCount);
        pnl = sum;
        drawdown = now.drawdown;
        lossStreak = now.streak;
        maxDrawdown = all.maxDrawdown;
        maxLossStreak = all.maxStreak;
        violations = marks;
        violatedTrades = marked;
        level = lv;
        haltedAt = halted;
    }
}
