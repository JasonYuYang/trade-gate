package tw.tradegate.core.practice;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import tw.tradegate.rules.MidTerm;
import tw.tradegate.rules.RuleConfig;

/** 規則的一條理由：代碼加數字，文字由畫面決定。 */
public final class Reason {
    public enum Code {
        /** value＝收盤價，limit＝200 日均線。 */
        ABOVE_SMA, BELOW_SMA, AT_SMA,
        /** value＝收盤價，limit＝20 日最高或最低收盤。 */
        AT_20D_HIGH, NOT_AT_20D_HIGH, AT_20D_LOW, NOT_AT_20D_LOW,
        /** value＝止損距離，limit＝最小止損距離（都是比例，0.005＝0.5%）。 */
        STOP_DISTANCE_OK, STOP_TOO_CLOSE,
        /** 山寨幣不做空；沒有數字，value 和 limit 是 NaN。 */
        ALT_NOT_SHORTED
    }

    public final Code code;
    /** 價格都是換算過的（第一根可見收盤＝100）。 */
    public final double value, limit;

    private Reason(Code code, double value, double limit) {
        this.code = code;
        this.value = value;
        this.limit = limit;
    }

    static List<Reason> of(MidTerm.Reading r, Category category, Scale scale) {
        List<Reason> out = new ArrayList<>();
        double c = scale.of(r.close);
        out.add(new Reason(r.aboveSma() ? Code.ABOVE_SMA : r.belowSma() ? Code.BELOW_SMA : Code.AT_SMA,
                c, scale.of(r.sma200)));
        // 均線決定方向之後，只有同方向的 20 日突破有意義
        if (r.aboveSma()) {
            out.add(new Reason(r.state == MidTerm.State.LONG ? Code.AT_20D_HIGH : Code.NOT_AT_20D_HIGH,
                    c, scale.of(r.high20)));
        } else if (r.belowSma()) {
            out.add(new Reason(r.state == MidTerm.State.SHORT ? Code.AT_20D_LOW : Code.NOT_AT_20D_LOW,
                    c, scale.of(r.low20)));
        }
        if (r.direction() != null) {
            out.add(new Reason(MidTerm.stopTooClose(r.stopDist) ? Code.STOP_TOO_CLOSE : Code.STOP_DISTANCE_OK,
                    r.stopDist, RuleConfig.MID_MIN_STOP_DIST));
            if (r.state == MidTerm.State.SHORT && category == Category.ALT) {
                out.add(new Reason(Code.ALT_NOT_SHORTED, Double.NaN, Double.NaN));
            }
        }
        return Collections.unmodifiableList(out);
    }

    @Override
    public String toString() {
        return code + "(" + value + ", " + limit + ")";
    }
}
