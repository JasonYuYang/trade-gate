package tw.tradegate;

import tw.tradegate.core.board.Board;
import tw.tradegate.core.board.Plan;
import tw.tradegate.core.board.StopAdvice;
import tw.tradegate.core.board.Words;
import tw.tradegate.rules.Direction;
import tw.tradegate.rules.LongTerm;
import tw.tradegate.rules.Market;

import java.util.ArrayList;
import java.util.List;

/** 大尺寸清單裡的一個幣要寫什麼。只決定，不碰 Android。 */
record Tile(String base, String pill, Kind kind, String price, Trend trend, List<Text> lines) {
    /** 右邊標籤的顏色：可開多是綠、可開空是紅，要處理或無法判斷是琥珀，其他是灰。 */
    enum Kind { LONG, SHORT, ACT, CALM }

    static Kind kind(Plan p) {
        if (p.canOpen()) return p.signal.direction == Direction.SHORT ? Kind.SHORT : Kind.LONG;
        return p.verdict == Plan.Verdict.UNKNOWN ? Kind.ACT : Kind.CALM;
    }

    record Text(String words, boolean warn) {}

    static Tile of(Board.Row r, boolean fresh) {
        List<Text> out = new ArrayList<>();
        Plan p = r.main();
        String pill;
        Kind kind;
        if (r.hedge != null) out.add(new Text(Words.hedge(r), r.hedgeTrouble()));
        if (r.alsoOpen() && !r.needsAction()) {
            pill = (p == r.shortTerm ? "短期" : "") + Words.verdict(p);
            kind = kind(p);
            out.add(new Text(Words.shortReason(r, p), false));
            for (StopAdvice s : r.stops) out.add(new Text("另有" + Face.stopWords(s, r, false), !Face.calm(s, r)));
        } else if (r.held() || r.hedgeTrouble()) {
            for (StopAdvice s : Face.urgent(r)) out.add(new Text(Face.stopWords(s, r, r.stops.size() > 1), !Face.calm(s, r)));
            pill = r.needsAction() ? "要處理" : "持倉";
            kind = r.needsAction() ? Kind.ACT : Kind.CALM;
        } else {
            pill = (p == r.shortTerm ? "短期" : "") + Words.verdict(p);
            kind = kind(p);
            out.add(new Text(Words.shortReason(r, p), false));
        }
        if (!r.check.tested) out.add(new Text(Words.UNTESTED_SHORT, true));
        if (Market.isMajor(r.symbol())) {
            Plan other = p == r.shortTerm ? r.mid : r.shortTerm;
            LongTerm.Reading l = r.check.longTerm;
            out.add(new Text(Words.strategy(other.strategy) + Words.verdict(other) + "・長期"
                    + (l == null || l.target == null ? "資料不足" : "目標 " + Words.percent(l.target)), false));
        }
        // 舊的或讀取失敗的價格不放：這裡沒有地方寫它是幾點的
        boolean priced = fresh && r.coin.price.value != null && r.coin.price.error == null;
        // 止損的話比較長，要讓它寫得下：好幾筆要處理，或資料是舊的，就不畫走勢
        int warns = 0;
        for (Text t : out) if (t.warn()) warns++;
        Trend trend = r.held() && (warns > 1 || !fresh) ? null : Trend.of(r.coin.daily.value);
        return new Tile(Words.base(r.symbol()), pill, kind, priced ? Words.price(r.coin.price.value) : null, trend, out);
    }
}
