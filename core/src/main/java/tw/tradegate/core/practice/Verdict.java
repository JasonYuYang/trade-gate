package tw.tradegate.core.practice;

import java.util.List;

/** 作答後的對照。只說符不符合規則，不說這筆會不會賺。 */
public final class Verdict {
    /** 使用者選的單能不能播放。 */
    public enum Play {
        /** 照使用者選的播放。 */
        OK,
        /** 使用者選不開。 */
        NOT_OPENED,
        /** 止損會落在獲利那一側或剛好等於現價，掛不出去。 */
        STOP_WRONG_SIDE,
        /** 止損距離不到 0.5%。 */
        STOP_TOO_CLOSE
    }

    public final Choice choice;
    /** 規則的答案。 */
    public final Choice rule;
    public final boolean matched;
    /** 這題是不是訊號題；作答前不能讓畫面知道。 */
    public final boolean signalQuestion;
    public final List<Reason> reasons;
    public final Play play;
    /**
     * 接下來播放的方向；NONE 表示兩邊都沒有開，直接揭曉。
     * 使用者的單播不了或選不開、但規則有開時，播放的是規則那一筆。
     */
    public final Choice playing;
    /** 播放那筆的進場價和初始止損（換算過）；沒有播放是 NaN。 */
    public final double entry, stop;

    Verdict(Choice choice, Choice rule, List<Reason> reasons, Play play, Choice playing, double entry, double stop) {
        this.choice = choice;
        this.rule = rule;
        this.matched = choice == rule;
        this.signalQuestion = rule != Choice.NONE;
        this.reasons = reasons;
        this.play = play;
        this.playing = playing;
        this.entry = entry;
        this.stop = stop;
    }
}
