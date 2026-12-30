package tw.tradegate.core.data;

import tw.tradegate.rules.Bar;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** K 棒加上 USDT 成交額（規則引擎用不到，成交額警告要用）。 */
public final class Candle {
    public final Bar bar;
    public final double quoteVolume;

    public Candle(Bar bar, double quoteVolume) {
        this.bar = bar;
        this.quoteVolume = quoteVolume;
    }

    public static List<Bar> bars(List<Candle> candles) {
        List<Bar> out = new ArrayList<>(candles.size());
        for (Candle c : candles) out.add(c.bar);
        return Collections.unmodifiableList(out);
    }

    /**
     * 拿掉結尾還沒收盤的。交易中途暫停的那根，幣安會把收盤時間提早（實際看過 MATICUSDT），
     * 所以也要等這根原本的週期結束才算。
     */
    static List<Candle> closedOnly(List<Candle> candles, long interval, long now) {
        int end = candles.size();
        while (end > 0) {
            Bar b = candles.get(end - 1).bar;
            if (now > Math.max(b.closeTime, b.openTime + interval - 1)) break;
            end--;
        }
        return Collections.unmodifiableList(new ArrayList<>(candles.subList(0, end)));
    }
}
