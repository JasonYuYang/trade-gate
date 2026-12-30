package tw.tradegate.core.practice;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import tw.tradegate.rules.Bar;

/**
 * 題目：作答前畫面能看到的全部東西。
 *
 * 這裡只存換算過的複本，沒有任何欄位指回原始日線，所以幣名、日期和之後的走勢都拿不到。
 */
public final class Question {
    /** 出題日之前顯示幾天；加上出題日共 121 根。 */
    public static final int DAYS_BEFORE = 120;

    public final Category category;
    /** 第 -120 天到第 0 天，不能修改。 */
    public final List<Candle> candles;

    Question(Category category, List<Bar> bars, int day, Scale scale) {
        this.category = category;
        List<Candle> out = new ArrayList<>();
        for (int d = -DAYS_BEFORE; d <= 0; d++) out.add(new Candle(d, bars, day + d, scale));
        candles = Collections.unmodifiableList(out);
    }

    @Override
    public String toString() {
        return "Question[" + category + "]";
    }
}
