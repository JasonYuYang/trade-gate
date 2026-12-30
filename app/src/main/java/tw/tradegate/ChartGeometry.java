package tw.tradegate;

import java.util.ArrayList;
import java.util.List;

/** K 線圖的座標換算：第幾格 → x、價格 → y。不碰 Android，可以直接測。 */
final class ChartGeometry {
    /** 要畫進圖裡的價格範圍；NaN 和無限大不算。 */
    static final class Range {
        private double lo = Double.POSITIVE_INFINITY, hi = Double.NEGATIVE_INFINITY;

        Range add(double... values) {
            for (double v : values) {
                if (Double.isNaN(v) || Double.isInfinite(v)) continue;
                lo = Math.min(lo, v);
                hi = Math.max(hi, v);
            }
            return this;
        }
    }

    final float left, top, right, bottom;
    /** 上下留白之後，圖的下緣和上緣代表的價格；一定 lo < hi。 */
    final double lo, hi;
    private final float slot;

    /** @param slots 橫向分成幾格，一格一根 */
    ChartGeometry(float left, float top, float right, float bottom, int slots, Range range) {
        this.left = left;
        this.top = top;
        this.right = Math.max(left, right);
        this.bottom = Math.max(top, bottom);
        slot = (this.right - left) / Math.max(1, slots);
        double a = range.lo, b = range.hi;
        if (a > b) { // 沒有任何可畫的價格
            a = 0;
            b = 1;
        }
        // 價格完全沒動時也要有高度，線才會畫在正中間
        double pad = b > a ? (b - a) * 0.04 : Math.max(Math.abs(a) * 0.01, 1e-9);
        lo = a - pad;
        hi = b + pad;
    }

    /** 第 i 格的中線。 */
    float x(int i) {
        return left + (i + 0.5f) * slot;
    }

    float slotStart(int i) {
        return left + i * slot;
    }

    /** 蠟燭實體的一半寬；兩根之間留空，太寬時封頂。 */
    float half(float max) {
        return Math.min(slot * 0.38f, max);
    }

    /** 超出範圍的價格貼在邊上，不會畫到圖外。 */
    float y(double price) {
        double f = (price - lo) / (hi - lo);
        return (float) (bottom - Math.max(0, Math.min(1, f)) * (bottom - top));
    }

    /** 3 到 6 個整齊的刻度（1、2、5 的倍數）。 */
    List<Double> ticks() {
        double raw = (hi - lo) / 4, unit = Math.pow(10, Math.floor(Math.log10(raw))), n = raw / unit;
        double step = unit * (n < 1.5 ? 1 : n < 3.5 ? 2 : n < 7.5 ? 5 : 10);
        List<Double> out = new ArrayList<>();
        for (long k = (long) Math.ceil(lo / step); k * step <= hi; k++) out.add(k * step);
        return out;
    }
}
