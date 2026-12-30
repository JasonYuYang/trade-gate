package tw.tradegate.core.practice;

import java.util.List;

import tw.tradegate.rules.Bar;
import tw.tradegate.rules.Indicators;
import tw.tradegate.rules.RuleConfig;

/**
 * 畫面上的一天。價格都換算成「第一根可見收盤＝100」，日期只有相對天數，所以認不出是哪個幣、哪一天。
 */
public final class Candle {
    /** 相對天數：出題日是 0，之前是負的，播放後是正的。 */
    public final int day;
    public final double open, high, low, close;
    /** 200 日均線；上市還不夠久的那幾天是 NaN，不畫。 */
    public final double sma200;
    /** 20 日最高與最低收盤（含當日）。 */
    public final double high20, low20;

    /** 指標只算到第 end 根為止。 */
    Candle(int day, List<Bar> bars, int end, Scale scale) {
        Bar b = bars.get(end);
        this.day = day;
        open = scale.of(b.open);
        high = scale.of(b.high);
        low = scale.of(b.low);
        close = scale.of(b.close);
        sma200 = Indicators.has(end, RuleConfig.SMA_DAYS)
                ? scale.of(Indicators.sma(bars, end, RuleConfig.SMA_DAYS)) : Double.NaN;
        high20 = scale.of(Indicators.highestClose(bars, end, RuleConfig.MID_CHANNEL));
        low20 = scale.of(Indicators.lowestClose(bars, end, RuleConfig.MID_CHANNEL));
    }
}
