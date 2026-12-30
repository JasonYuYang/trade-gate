package tw.tradegate.core.practice;

import tw.tradegate.rules.Market;

/** 答題需要知道能不能做空，所以只給類別，不給幣名。 */
public enum Category {
    /** 主流幣：可以做空。 */
    MAJOR,
    /** 山寨幣：不做空。 */
    ALT;

    static Category of(String symbol) {
        return Market.isMajor(symbol) ? MAJOR : ALT;
    }
}
