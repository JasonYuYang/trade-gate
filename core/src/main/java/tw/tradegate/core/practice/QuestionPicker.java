package tw.tradegate.core.practice;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import tw.tradegate.core.Kv;
import tw.tradegate.rules.Bar;
import tw.tradegate.rules.Bars;
import tw.tradegate.rules.Direction;
import tw.tradegate.rules.MidTerm;
import tw.tradegate.rules.RuleConfig;

/**
 * 出題。每兩題一組，一題訊號、一題非訊號，先後隨機，所以每組都剛好各半。
 *
 * 同一組的兩題用同一類幣（主流或山寨）：做空訊號只有主流幣才有，
 * 不這樣做的話，看到「主流幣」就能猜是訊號題。
 *
 * 選題只看到出題日為止的資料；之後的走勢不影響會不會被選到，免得題目偏向某種結果。
 * 目前這組的進度和最近出過的題存在 Kv，畫面重建也不會重來。
 */
public final class QuestionPicker {
    /** 出題日之前、之後至少要有幾根。 */
    public static final int MIN_BEFORE = 200, MIN_AFTER = 30;
    static final String KEY = "practice.picker";
    /** 記住最近幾題；同一個幣要離那些題至少這麼多天，不然圖幾乎一樣。 */
    static final int RECENT = 20, MIN_APART_DAYS = 20;
    private static final int TRIES = 50;

    private static final class Coin {
        final String symbol;
        final List<Bar> bars;
        final List<Integer> longs = new ArrayList<>(), shorts = new ArrayList<>(), others = new ArrayList<>();

        Coin(String symbol, List<Bar> bars) {
            this.symbol = symbol;
            this.bars = bars;
            for (int t = MIN_BEFORE; t + MIN_AFTER < bars.size(); t++) {
                Direction d = Day.opens(MidTerm.read(bars.subList(0, t + 1)), symbol);
                (d == null ? others : d == Direction.LONG ? longs : shorts).add(t);
            }
        }

        boolean has(boolean signal) {
            return signal ? !(longs.isEmpty() && shorts.isEmpty()) : !others.isEmpty();
        }
    }

    private static final class Asked {
        final String symbol;
        final long time;

        Asked(String symbol, long time) {
            this.symbol = symbol;
            this.time = time;
        }
    }

    private final Random random;
    private final Kv kv;
    /** 可以出題的幣，依類別分組；每一組都同時有訊號日和非訊號日。 */
    private final List<List<Coin>> groups = new ArrayList<>();
    private final List<Asked> recent = new ArrayList<>();
    /** 這組還欠的那一題是不是訊號題；null 表示要開新的一組。 */
    private Boolean owed;
    private int owedGroup;

    /** @param daily 每個幣已收盤的日線；有缺漏的幣不出題 */
    public QuestionPicker(Map<String, List<Bar>> daily, Random random, Kv kv) {
        this.random = random;
        this.kv = kv;
        List<Coin> all = new ArrayList<>(), major = new ArrayList<>(), alt = new ArrayList<>();
        // 排序過，同一個種子才會出同樣的題，不受 Map 的順序影響
        for (Map.Entry<String, List<Bar>> e : new TreeMap<>(daily).entrySet()) {
            List<Bar> bars = Collections.unmodifiableList(new ArrayList<>(e.getValue()));
            if (Bars.check(bars, RuleConfig.DAY_MS) != Bars.Problem.OK) continue;
            Coin c = new Coin(e.getKey(), bars);
            all.add(c);
            (Category.of(c.symbol) == Category.MAJOR ? major : alt).add(c);
        }
        if (usable(major)) groups.add(major);
        if (usable(alt)) groups.add(alt);
        // 資料很少時退一步，至少維持各半
        if (groups.isEmpty() && usable(all)) groups.add(all);
        load();
    }

    private static boolean usable(List<Coin> coins) {
        return !with(coins, true).isEmpty() && !with(coins, false).isEmpty();
    }

    private static List<Coin> with(List<Coin> coins, boolean signal) {
        List<Coin> out = new ArrayList<>();
        for (Coin c : coins) if (c.has(signal)) out.add(c);
        return out;
    }

    /** 資料夠不夠出題；false 時要顯示「資料不足」。 */
    public boolean available() {
        return !groups.isEmpty();
    }

    /** 下一題。available() 是 false 時丟例外。 */
    public Session next() {
        if (!available()) throw new IllegalStateException("not enough data");
        boolean signal;
        int group;
        if (owed == null) {
            signal = random.nextBoolean();
            group = randomGroup();
            owed = !signal;
            owedGroup = group;
        } else {
            signal = owed;
            group = Math.min(owedGroup, groups.size() - 1);
            owed = null;
        }
        Session s = pick(with(groups.get(group), signal), signal);
        save();
        return s;
    }

    /** 依幣數加權，每個幣被抽到的機會才差不多。 */
    private int randomGroup() {
        int n = 0;
        for (List<Coin> g : groups) n += g.size();
        int k = random.nextInt(n), g = 0;
        while (k >= groups.get(g).size()) k -= groups.get(g++).size();
        return g;
    }

    private Session pick(List<Coin> coins, boolean signal) {
        Coin best = null;
        int bestDay = 0;
        long bestGap = -1;
        for (int i = 0; i < TRIES && bestGap < MIN_APART_DAYS; i++) {
            Coin c = coins.get(random.nextInt(coins.size()));
            List<Integer> days = c.others;
            // 做多、做空都有的幣，兩個方向各半
            if (signal) days = c.shorts.isEmpty() || !c.longs.isEmpty() && random.nextBoolean() ? c.longs : c.shorts;
            int day = days.get(random.nextInt(days.size()));
            long gap = gapDays(c.symbol, c.bars.get(day).openTime);
            if (gap > bestGap) {
                best = c;
                bestDay = day;
                bestGap = gap;
            }
        }
        recent.add(new Asked(best.symbol, best.bars.get(bestDay).openTime));
        while (recent.size() > RECENT) recent.remove(0);
        return new Session(best.symbol, best.bars, bestDay);
    }

    /** 離同一個幣最近出過的題幾天；沒出過就當成無限遠。 */
    private long gapDays(String symbol, long time) {
        long gap = Long.MAX_VALUE;
        for (Asked a : recent) {
            if (a.symbol.equals(symbol)) gap = Math.min(gap, Math.abs(a.time - time) / RuleConfig.DAY_MS);
        }
        return gap;
    }

    private void load() {
        String text = kv.get(KEY);
        if (text == null) return;
        try {
            JSONObject o = new JSONObject(text);
            JSONArray a = o.getJSONArray("recent");
            for (int i = 0; i < a.length(); i++) {
                JSONObject q = a.getJSONObject(i);
                recent.add(new Asked(q.getString("symbol"), q.getLong("time")));
            }
            if (o.has("owed")) {
                owedGroup = Math.max(0, o.getInt("group"));
                owed = o.getBoolean("owed");
            }
        } catch (JSONException e) {
            // 這只影響會不會重複出題，壞掉就重新開始
            recent.clear();
            owed = null;
        }
    }

    private void save() {
        try {
            JSONArray a = new JSONArray();
            for (Asked q : recent) a.put(new JSONObject().put("symbol", q.symbol).put("time", q.time));
            JSONObject o = new JSONObject().put("recent", a);
            if (owed != null) o.put("owed", owed.booleanValue()).put("group", owedGroup);
            kv.put(KEY, o.toString());
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    public String toString() {
        return "QuestionPicker";
    }
}
