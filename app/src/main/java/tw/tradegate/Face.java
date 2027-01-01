package tw.tradegate;

import tw.tradegate.core.board.Board;
import tw.tradegate.core.board.Busy;
import tw.tradegate.core.board.Plan;
import tw.tradegate.core.board.StopAdvice;
import tw.tradegate.core.board.Words;
import tw.tradegate.core.data.ErrorKind;
import tw.tradegate.rules.CoinCheck;
import tw.tradegate.rules.Direction;
import tw.tradegate.rules.LongTerm;

import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

/**
 * 小工具上寫什麼、放得下多少。只決定，不碰 Android：字的大小由 Measure 量，畫由 Widgets 做。
 * 長度單位都是 dp。
 */
final class Face {
    /** 顏色的意思，不是顏色本身。UP、DOWN 只給「多」「空」用。 */
    enum Tone { INK, SUB, OLD, WARN, UP, DOWN }

    interface Measure {
        /** 使用者的字體大小下，sp 是幾 dp。 */
        float dp(float sp);

        float width(String s, float size, boolean bold);

        /** 寬度只有 room 時，折行後的總高。 */
        float height(String s, float size, boolean bold, float room);
    }

    static final class Seg {
        final String text;
        final Tone tone;
        final boolean bold;
        final float sp;

        Seg(String text, Tone tone, boolean bold, float sp) {
            this.text = text;
            this.tone = tone;
            this.bold = bold;
            this.sp = sp;
        }
    }

    /** 再擠也不縮到這麼小（dp）；使用者自己把字調得更小時照他的。 */
    private static final float SMALLEST = 11;

    static float size(Seg s, Measure m, float k) {
        float full = m.dp(s.sp);
        return Math.max(Math.min(SMALLEST, full), full * k);
    }

    /** 不拆開的一小段，例如「可開」加「多」。 */
    static final class Piece {
        final List<Seg> segs;
        /** 前面要放哪個幣的圖示；沒有是 null。 */
        String icon;
        /** 第一欄要對齊時的最小寬度。 */
        float min;

        Piece(Seg... segs) {
            this.segs = List.of(segs);
        }

        float width(Measure m, float k) {
            float w = icon == null ? 0 : icon(m, k) + ICON_GAP;
            for (Seg s : segs) w += m.width(s.text, size(s, m, k), s.bold);
            return w;
        }

        float height(Measure m, float k, float room) {
            float h = icon == null ? 0 : icon(m, k);
            for (Seg s : segs) h = Math.max(h, m.height(s.text, size(s, m, k), s.bold, room));
            return h;
        }

        String text() {
            StringBuilder b = new StringBuilder();
            for (Seg s : segs) b.append(s.text);
            return b.toString();
        }
    }

    /** 排好的一列。 */
    static final class Line {
        final List<Piece> pieces = new ArrayList<>();
        float width, height;
    }

    static final float ICON_GAP = 6, GAP = 8, PAD_V = 8, SIDE = 16, BUTTON = 48;
    private static final float TITLE = 16, STATUS = 12, COUNTS = 13, COIN = 15, VERDICT = 14, REASON = 13, FOOT = 12;

    private Face() {}

    /** 依序放進同一列，放不下就換下一列；比整列還寬的自己一列、在裡面折行。所以寬度不夠也不會截字。 */
    static List<Line> flow(List<Piece> pieces, float room, float k, Measure m) {
        List<Line> out = new ArrayList<>();
        Line line = null;
        for (Piece p : pieces) {
            float w = Math.max(p.min, p.width(m, k));
            if (line == null || line.width + GAP + w > room) {
                line = new Line();
                out.add(line);
            } else {
                line.width += GAP;
            }
            line.pieces.add(p);
            line.width += w;
            line.height = Math.max(line.height, p.height(m, k, room));
        }
        return out;
    }

    /** 用「・」隔開的一句：放不下時從「・」換行，不會把「不開 5」拆成兩半。 */
    static List<Line> dots(String text, Tone tone, float sp, float room, float k, Measure m) {
        List<Line> out = new ArrayList<>();
        String line = null;
        for (String part : text.split("・")) {
            String longer = line == null ? part : line + "・" + part;
            if (line != null && one(longer, tone, false, sp).width(m, k) > room) {
                out.addAll(flow(List.of(one(line, tone, false, sp)), room, k, m));
                line = part;
            } else {
                line = longer;
            }
        }
        out.addAll(flow(List.of(one(line, tone, false, sp)), room, k, m));
        return out;
    }

    static float height(List<Line> lines) {
        float h = 0;
        for (Line l : lines) h += l.height;
        return h;
    }

    private static Piece one(String text, Tone tone, boolean bold, float sp) {
        return new Piece(new Seg(text, tone, bold, sp));
    }

    /** 圖示和代號的字差不多高。 */
    static float icon(Measure m, float k) {
        return m.dp(COIN) * k * 1.2f;
    }

    private static Piece coin(Board.Row r) {
        Piece p = one(Words.base(r.symbol()), Tone.INK, true, COIN);
        p.icon = Words.base(r.symbol());
        return p;
    }

    // ---- 文字 ----

    /** 可開多是綠、可開空是紅；藍色只給能按的東西。 */
    static Piece verdict(Plan p) {
        String v = Words.verdict(p);
        if (p.canOpen()) return one(v, p.signal.direction == Direction.SHORT ? Tone.DOWN : Tone.UP, true, VERDICT);
        return one(v, p.verdict == Plan.Verdict.UNKNOWN ? Tone.WARN
                : p.verdict == Plan.Verdict.NO_DATA ? Tone.OLD : Tone.INK, true, VERDICT);
    }

    private static Piece reason(String text, Plan p) {
        return one(text, p.verdict == Plan.Verdict.NO_DATA ? Tone.OLD : Tone.SUB, false, REASON);
    }

    /** 同一個幣有好幾筆時先看哪一筆：越前面越急。 */
    private static final List<StopAdvice.Action> URGENT = List.of(StopAdvice.Action.EXIT_NOW,
            StopAdvice.Action.MAYBE_HIT, StopAdvice.Action.MOVE, StopAdvice.Action.NO_DATA, StopAdvice.Action.KEEP,
            StopAdvice.Action.NONE);

    static List<StopAdvice> urgent(Board.Row r) {
        List<StopAdvice> out = new ArrayList<>(r.stops);
        // 同樣是長期，要賣的排在自己長抱的前面，不然只看得到「不用賣」
        out.sort(java.util.Comparator.comparingInt((StopAdvice s) -> URGENT.indexOf(s.action)).thenComparing(s -> s.holding.own));
        return out;
    }

    /** 照長期規則今天要賣；自己長抱的不算。 */
    static boolean sell(StopAdvice s, Board.Row r) {
        return !s.holding.own && s.action == StopAdvice.Action.NONE && r.longAdvice == LongTerm.Advice.SELL_ALL;
    }

    /** 今天不用動。 */
    static boolean calm(StopAdvice s, Board.Row r) {
        return !sell(s, r) && (s.action == StopAdvice.Action.KEEP || s.action == StopAdvice.Action.NONE);
    }

    static String stopWords(StopAdvice s, Board.Row r, boolean label) {
        String text = !sell(s, r) ? Words.stop(s) : Words.closeFirst(r).isEmpty() ? "長期目標 0%，" + (r.mixed() ? "照規則的要賣出" : "要賣出")
                : "長期目標 0%；" + (r.mixed() ? "照規則的" : "") + (r.manyRule() ? "想全部賣，要" : "想賣，要") + Words.closeFirst(r);
        return label ? Words.strategy(s.holding.strategy) + "：" + text : text;
    }

    /** 每筆持倉一行；分很多次買的長期會說一樣的話，只寫一次。 */
    static List<Tile.Text> stopLines(List<StopAdvice> all, Board.Row r, boolean label) {
        java.util.LinkedHashSet<Tile.Text> out = new java.util.LinkedHashSet<>();
        for (StopAdvice s : all) out.add(new Tile.Text(stopWords(s, r, label), !calm(s, r)));
        return new ArrayList<>(out);
    }

    private static Piece stop(StopAdvice s, Board.Row r, boolean label) {
        boolean calm = calm(s, r);
        return one(stopWords(s, r, label), calm ? Tone.INK : Tone.WARN, !calm, VERDICT);
    }

    /** 中尺寸的一個幣：有持倉就先說止損，否則說結論和最重要的一條理由。 */
    static List<Piece> brief(Board.Row r) {
        List<Piece> out = new ArrayList<>();
        out.add(coin(r));
        if (r.hedgeTrouble()) {
            out.add(one(Words.hedge(r), Tone.WARN, true, VERDICT));
            // 價格一漲，碰到止損和避險要處理常常同時發生，不能只說一件
            if (r.held() && !calm(urgent(r).get(0), r) && !sell(urgent(r).get(0), r)) out.add(stop(urgent(r).get(0), r, true));
            else if (Words.signalToo(r) != null) out.add(one(Words.signalToo(r), Tone.SUB, false, REASON));
            else if (r.held()) out.add(one("另 " + r.stops.size() + " 筆持倉", Tone.SUB, false, REASON));
            return out;
        }
        if (r.shortToo()) {
            out.add(verdict(r.main()));
            out.add(stop(urgent(r).get(0), r, true));
            return out;
        }
        if (r.held()) {
            out.add(stop(urgent(r).get(0), r, r.stops.size() > 1));
            if (r.stops.size() > 1) out.add(one("另 " + (r.stops.size() - 1) + " 筆持倉", Tone.SUB, false, REASON));
            if (!r.check.tested) out.add(untested());
            return out;
        }
        Plan p = r.main();
        out.add(verdict(p));
        if (!r.check.tested) out.add(untested());
        out.add(reason((p == r.shortTerm ? "短期：" : "") + Words.shortReason(r, p), p));
        return out;
    }

    /** 位置不夠放整句時：只留要做什麼。@param rest 要不要說這個幣還有幾筆持倉 */
    static List<Piece> tight(Board.Row r, boolean rest) {
        List<Piece> out = new ArrayList<>();
        out.add(coin(r));
        if (r.hedgeTrouble()) {
            boolean both = r.held() && !calm(urgent(r).get(0), r) && !sell(urgent(r).get(0), r);
            out.add(one(both ? "止損和避險要處理" : "避險空單要處理", Tone.WARN, true, VERDICT));
            return out;
        }
        if (!r.held() || r.shortToo()) {
            out.add(verdict(r.main()));
            if (!r.check.tested) out.add(untested());
            return out;
        }
        StopAdvice s = urgent(r).get(0);
        switch (s.action) {
            case EXIT_NOW: out.add(one("已越過止損，出場", Tone.WARN, true, VERDICT)); break;
            case MAYBE_HIT: out.add(one("碰過止損，請確認", Tone.WARN, true, VERDICT)); break;
            case MOVE: out.add(one("止損移到 " + Words.price(s.to), Tone.WARN, true, VERDICT)); break;
            case NO_DATA: out.add(one("止損算不出來", Tone.WARN, true, VERDICT)); break;
            default:
                // 整句太長，最小的小工具會被切掉一半，只剩前面的數字
                if (sell(s, r) && !Words.closeFirst(r).isEmpty()) out.add(one("要賣出，先平避險，點開看", Tone.WARN, true, VERDICT));
                else out.add(stop(s, r, false));
        }
        if (rest && r.stops.size() > 1) out.add(one("另 " + (r.stops.size() - 1) + " 筆", Tone.SUB, false, REASON));
        return out;
    }

    private static Piece untested() {
        return one(Words.UNTESTED_SHORT, Tone.WARN, false, REASON);
    }

    /** 前面寫是哪一天的判斷：背景工作被系統停掉時，昨天的畫面會一直留在桌面上，要看得出來。 */
    static String counts(Board b, ZoneId zone) {
        return Words.date(b.now, zone) + "・" + Words.counts(b);
    }

    /** 大尺寸下面就是整份清單，不用再數一次，直接說結論。 */
    static String today(Board b, ZoneId zone) {
        return Words.date(b.now, zone) + "・" + Words.today(b);
    }

    static String more(List<Board.Row> hidden) {
        int act = 0;
        for (Board.Row r : hidden) if (r.needsAction()) act++;
        return "還有 " + hidden.size() + " 個" + (act > 0 ? "，其中 " + act + " 個要處理" : "") + "，點開看";
    }

    // ---- 整個小工具 ----

    /** 要畫的東西。board 是 null 表示讀不到儲存的資料。 */
    static final class Source {
        final Board board;
        final Busy.State busy;
        final ZoneId zone;
        /** 還沒有資料時，上次為什麼失敗；不知道是 null。 */
        final ErrorKind why;
        final long now;

        Source(Board board, Busy.State busy, ZoneId zone, ErrorKind why, long now) {
            this.board = board;
            this.busy = busy;
            this.zone = zone;
            this.why = why;
            this.now = now;
        }

        static Source broken(ZoneId zone, long now) {
            return new Source(null, Busy.State.IDLE, zone, null, now);
        }

        /** 沒有清單可列時整塊顯示的話；有清單是 null。 */
        String message() {
            if (board == null) return "讀不到手機上的資料，點 ↻ 重試";
            if (board.rows.isEmpty()) return "觀察清單是空的，點開 App 新增幣種";
            if (board.freshness != Board.Freshness.EMPTY || board.holdingCount > 0) return null;
            if (busy == Busy.State.BUSY) return "第一次讀取，請等一下";
            return (why == null ? "" : Words.error(why) + "。") + "還沒有資料，點 ↻ 重試";
        }
    }

    /** 排好的整面。 */
    static final class Layout {
        /** 字縮成幾倍。 */
        float k;
        List<Line> head = List.of(), counts = List.of(), foot = List.of(), more = List.of(), message = List.of();
        /** 中尺寸放得下的幣；大尺寸的清單另外捲動，這裡是空的。 */
        List<Board.Row> rows = List.of();
        List<List<Line>> rowLines = List.of();
        /** 每個幣上下各留多少。 */
        float rowPad = ROW_PAD;

        float headHeight() {
            return Math.max(BUTTON, height(head));
        }

        float rowsHeight() {
            float h = 0;
            for (List<Line> l : rowLines) h += height(l) + 2 * rowPad;
            return h;
        }

        float total() {
            return 2 * PAD_V + headHeight() + height(counts) + rowsHeight() + height(more) + height(message) + height(foot);
        }
    }

    private static final float ROW_PAD = 2, ROW_PAD_MAX = 7;

    /** 字最多縮到多小：一般大小縮一成；使用者放得越大可以縮越多，但一定比一般大。 */
    static float minScale(Measure m) {
        float font = m.dp(10) / 10;
        return Math.min(1, Math.max(0.9f, 0.9f + 0.4f * (font - 1)) / font);
    }

    /** 標題、狀態、統計和最後一行。 */
    private static Layout frame(Source s, float w, float k, boolean counts, boolean foot, boolean large, Measure m) {
        Layout l = new Layout();
        l.k = k;
        float room = w - 2 * SIDE, headRoom = w - SIDE - BUTTON;
        List<Piece> head = new ArrayList<>();
        head.add(one("開單守門", Tone.INK, true, TITLE));
        String msg = s.message();
        if (s.board == null) {
            head.add(one(Words.time(s.now, s.now, s.zone) + " 讀取失敗", Tone.WARN, true, STATUS));
        } else if (msg == null || s.busy == Busy.State.BUSY) {
            boolean warn = Words.statusIsWarning(s.board, s.busy);
            String status = Words.status(s.board, s.busy, s.zone);
            // 沒有統計那行時，日期改放這裡，理由見 counts()
            if (!counts && !warn && s.busy == Busy.State.IDLE) status = Words.date(s.board.now, s.zone) + " " + status;
            head.add(one(status, warn ? Tone.WARN : Tone.SUB, warn, STATUS));
        }
        l.head = flow(head, headRoom, k, m);
        if (msg != null) {
            l.message = flow(List.of(one(msg, s.board == null ? Tone.WARN : Tone.INK, false, VERDICT)), room, k, m);
            return l;
        }
        if (counts) {
            String text = large ? today(s.board, s.zone) : counts(s.board, s.zone);
            Tone t = s.board.freshness == Board.Freshness.FRESH ? Tone.INK : Tone.OLD;
            List<Line> beside = dots(text, t, COUNTS, headRoom, k, m);
            // 標題那塊至少有按鈕那麼高，放得下就寫在標題下面，不另外占一行
            if (beside.size() == 1 && beside.get(0).width <= headRoom && height(l.head) + height(beside) <= Math.max(BUTTON, height(l.head) + 1)) {
                l.head.addAll(beside);
            } else {
                l.counts = dots(text, t, COUNTS, room, k, m);
            }
        }
        if (foot) {
            l.foot = dots(Words.openRisk(s.board) + "・" + Words.nextEvent(s.board, s.zone),
                    s.board.freshness == Board.Freshness.FRESH ? Tone.SUB : Tone.OLD, FOOT, room, k, m);
        }
        return l;
    }

    /** 第一欄對齊；太長的代號不拖著別人一起變寬。 */
    private static void align(List<List<Piece>> blocks, float k, Measure m) {
        float limit = m.dp(COIN) * k * 4 + icon(m, k) + ICON_GAP, col = 0;
        for (List<Piece> b : blocks) {
            float w = b.get(0).width(m, k);
            if (b.size() > 1 && w <= limit) col = Math.max(col, w);
        }
        for (List<Piece> b : blocks) if (b.size() > 1) b.get(0).min = col;
    }

    /**
     * 中尺寸。放不下時先縮字，再拿掉最後一行，再拿掉統計，最後才把句子縮短、字再小一點。
     * 標題的狀態和最急的那個幣一定在。
     */
    static Layout medium(Source s, float w, float h, Measure m) {
        float floor = minScale(m);
        float least = Math.min(floor, 0.75f * 10 / m.dp(10));
        if (s.message() != null) {
            Layout l = null;
            for (float k = 1; k > least - 0.001f; k -= 0.05f) {
                l = frame(s, w, k, false, false, false, m);
                if (l.total() <= h) break;
            }
            return l;
        }
        List<Board.Row> all = s.board.byUrgency();
        int act = 0;
        for (Board.Row r : all) if (r.needsAction()) act++;
        int want = Math.min(all.size(), Math.max(2, Math.min(3, act)));
        // 至少幾個幣、有沒有統計、有沒有最後一行、句子縮短到哪一級
        List<int[]> tries = new ArrayList<>(List.of(new int[] {want, 1, 1, 0}));
        // 好幾個持倉要動手：全部列出來，比句子完整重要
        for (int n = want; act > 1 && n > 1; n--) tries.addAll(List.of(new int[] {n, 1, 1, 1}, new int[] {n, 1, 0, 1}));
        tries.addAll(List.of(new int[] {1, 1, 1, 0}, new int[] {1, 1, 0, 0}, new int[] {1, 0, 0, 0}, new int[] {1, 0, 0, 2}));
        for (int[] t : tries) {
            float min = t[3] == 2 ? least : floor;
            for (float k = 1; k > min - 0.001f; k -= 0.05f) {
                Layout l = fill(frame(s, w, k, t[1] == 1, t[2] == 1, false, m), all, t[3], w, h, m);
                if (l.rows.size() >= t[0]) return l;
            }
        }
        // 連一個幣都放不下（比最小尺寸還小）：還是放最急的那個
        Layout l = frame(s, w, least, false, false, false, m);
        put(l, all, 1, 2, w, m);
        l.rowPad = 0;
        l.more = List.of();
        return l;
    }

    private static Layout fill(Layout l, List<Board.Row> all, int tight, float w, float h, Measure m) {
        for (int n = all.size(); n > 0; n--) {
            put(l, all, n, tight, w, m);
            float spare = h - l.total();
            if (spare < 0) continue;
            l.rowPad = Math.min(ROW_PAD_MAX, ROW_PAD + spare / (2 * n));
            return l;
        }
        l.rows = List.of();
        return l;
    }

    private static void put(Layout l, List<Board.Row> all, int n, int tight, float w, Measure m) {
        float room = w - 2 * SIDE;
        List<List<Piece>> blocks = new ArrayList<>();
        l.rows = all.subList(0, n);
        for (Board.Row r : l.rows) blocks.add(tight > 0 ? tight(r, tight == 1) : brief(r));
        align(blocks, l.k, m);
        l.rowLines = new ArrayList<>();
        for (List<Piece> b : blocks) l.rowLines.add(flow(b, room, l.k, m));
        List<Board.Row> hidden = all.subList(n, all.size());
        boolean act = false;
        for (Board.Row r : hidden) act |= r.needsAction();
        l.more = hidden.isEmpty() ? List.of()
                : flow(List.of(one(more(hidden), act ? Tone.WARN : Tone.SUB, act, FOOT)), room, l.k, m);
    }

    /** 大尺寸的外框：清單至少要有一半的高度。 */
    static Layout large(Source s, float w, float h, Measure m) {
        float floor = minScale(m);
        Layout l = null;
        for (boolean foot : new boolean[] {true, false}) {
            for (float k = 1; k > floor - 0.001f; k -= 0.05f) {
                l = frame(s, w, k, true, foot, true, m);
                if (l.total() <= (l.message.isEmpty() ? h / 2 : h)) return l;
            }
        }
        return l;
    }

    /** 大尺寸的順序和中尺寸一樣，要動手的在最上面，不用捲就看得到。 */
    static List<Board.Row> list(Source s) {
        return s.board == null || s.message() != null ? List.of() : s.board.byUrgency();
    }
}
