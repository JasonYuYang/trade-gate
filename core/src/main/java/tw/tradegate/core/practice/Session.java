package tw.tradegate.core.practice;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import tw.tradegate.rules.Bar;
import tw.tradegate.rules.Direction;
import tw.tradegate.rules.Market;
import tw.tradegate.rules.MidTerm;
import tw.tradegate.rules.MidTermReplay.Exit;
import tw.tradegate.rules.Strategy;

/**
 * 一題從作答到揭曉。順序固定：question → answer → step（直到 finished）→ reveal。
 *
 * 之後的日線只在這裡的私有欄位；要先作答、再一天一天 step 才拿得到，順序不對就丟例外。
 * 任何公開的東西（包含 toString 和例外訊息）都不提幣名、日期或還剩幾天。
 *
 * 通道中點只會在現價的一側，所以同一天最多只有一個方向掛得出止損：
 * 使用者和規則如果都有開，一定是同一筆，播放一筆就夠。
 */
public final class Session {
    private final String symbol;
    private final List<Bar> bars;
    private final int day;
    private final Scale scale;
    private final Question question;
    private final List<Step> steps = new ArrayList<>();
    private Verdict verdict;
    private Position position;

    /** @param day 出題日在 bars 的索引 */
    Session(String symbol, List<Bar> bars, int day) {
        this.symbol = symbol;
        this.bars = bars;
        this.day = day;
        scale = new Scale(bars.get(day - Question.DAYS_BEFORE).close);
        question = new Question(Category.of(symbol), bars, day, scale);
    }

    public Question question() {
        return question;
    }

    /** 只能答一次。 */
    public Verdict answer(Choice choice) {
        if (choice == null) throw new NullPointerException("choice");
        if (verdict != null) throw new IllegalStateException("already answered");
        MidTerm.Reading r = readAt(day);
        Direction rule = Day.opens(r, symbol);
        Verdict.Play play = playable(choice.direction(), r);
        Direction dir = play == Verdict.Play.OK ? choice.direction() : rule;
        if (dir != null) position = new Position(dir, r.close, r.stop);
        verdict = new Verdict(choice, Choice.of(rule), Reason.of(r, question.category, scale), play, Choice.of(dir),
                dir == null ? Double.NaN : scale.of(r.close), dir == null ? Double.NaN : scale.of(r.stop));
        return verdict;
    }

    private static Verdict.Play playable(Direction d, MidTerm.Reading r) {
        if (d == null) return Verdict.Play.NOT_OPENED;
        if (MidTerm.stopAlreadyPassed(d, r.stop, r.close)) return Verdict.Play.STOP_WRONG_SIDE;
        return MidTerm.stopTooClose(r.stopDist) ? Verdict.Play.STOP_TOO_CLOSE : Verdict.Play.OK;
    }

    /** 還沒作答是 null。 */
    public Verdict verdict() {
        return verdict;
    }

    /** 目前播到第幾天；出題日是 0。 */
    public int day() {
        return steps.size();
    }

    /** 已經播放過的每一天，不能修改。 */
    public List<Step> steps() {
        return Collections.unmodifiableList(new ArrayList<>(steps));
    }

    /** 可以揭曉了：兩邊都沒開、已出場，或資料播完。作答前一律是 false。 */
    public boolean finished() {
        return verdict != null && (position == null || position.exit != Exit.OPEN || last() == bars.size() - 1);
    }

    /** 往後播一天，只揭開這一根。 */
    public Step step() {
        if (verdict == null) throw new IllegalStateException("answer first");
        if (finished()) throw new IllegalStateException("finished");
        int i = last() + 1;
        Bar b = bars.get(i);
        double before = position.stop;
        position.next(b, readAt(i));
        boolean open = position.exit == Exit.OPEN;
        Step s = new Step(new Candle(i - day, bars, i, scale),
                position.exit == Exit.STOP && position.exitPrice != before,
                scale.of(before), scale.of(position.stop),
                open && MidTerm.stopAlreadyPassed(position.dir, position.stop, b.close),
                position.exit, open ? Double.NaN : scale.of(position.exitPrice));
        steps.add(s);
        return s;
    }

    /** 播完才能看是哪個幣、哪一天。 */
    public Reveal reveal() {
        if (!finished()) throw new IllegalStateException("not finished");
        Reveal.Trade t = position == null ? null : new Reveal.Trade(position, cost(position.dir));
        return new Reveal(symbol, bars.get(day - Question.DAYS_BEFORE).openTime, bars.get(day).openTime,
                bars.get(last()).openTime, bars.get(day).close,
                verdict.play == Verdict.Play.OK ? t : null, verdict.signalQuestion ? t : null);
    }

    /** 使用者硬要做空山寨幣時規則沒有對應的市場；做空只能用合約，就用合約成本。 */
    private double cost(Direction d) {
        Market m = Market.of(Strategy.MID, symbol, d);
        return (m == null ? Market.FUTURES : m).cost();
    }

    private int last() {
        return day + steps.size();
    }

    /** 只把到第 i 根為止的資料交給規則。 */
    private MidTerm.Reading readAt(int i) {
        return MidTerm.read(bars.subList(0, i + 1));
    }

    @Override
    public String toString() {
        return "Session[" + question + ", day " + day() + "]";
    }
}
