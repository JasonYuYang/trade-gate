package tw.tradegate.core;

/** 長期現貨怎麼抱（docs/hold.md）。 */
public enum Keep {
    /** 照長期規則，要賣也提醒。 */
    RULE,
    /** 自己長抱：不提醒賣，低於目標時還是說可以買。 */
    OWN_BUY,
    /** 自己長抱：不提醒賣，也不提醒買。 */
    OWN;

    public boolean own() {
        return this != RULE;
    }
}
