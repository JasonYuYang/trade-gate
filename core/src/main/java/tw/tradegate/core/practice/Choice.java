package tw.tradegate.core.practice;

import tw.tradegate.rules.Direction;

/** 使用者的答案，也用來表示規則的答案。 */
public enum Choice {
    LONG, SHORT, NONE;

    Direction direction() {
        return this == LONG ? Direction.LONG : this == SHORT ? Direction.SHORT : null;
    }

    static Choice of(Direction d) {
        return d == null ? NONE : d == Direction.LONG ? LONG : SHORT;
    }
}
