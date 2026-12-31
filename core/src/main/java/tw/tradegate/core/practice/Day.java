package tw.tradegate.core.practice;

import tw.tradegate.rules.Direction;
import tw.tradegate.rules.Market;
import tw.tradegate.rules.MidTerm;
import tw.tradegate.rules.Strategy;

/** 某一天收盤時規則會怎麼做。出題和作答共用，免得兩邊對「訊號日」的看法不同。 */
final class Day {
    private Day() {}

    /** 規則要開的方向；不開是 null（沒訊號、止損太近、山寨幣做空都算不開）。 */
    static Direction opens(MidTerm.Reading r, String symbol) {
        Direction d = r.direction();
        if (d == null || Market.of(Strategy.MID, symbol, d) == null || MidTerm.stopTooClose(r.stopDist)) return null;
        return d;
    }
}
