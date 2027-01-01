package tw.tradegate.core.ledger;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * 給試算表看的 CSV，一筆一列（RFC 4180：逗號、CRLF、雙引號）。只出不進，要還原請用 JSON。
 * 開頭有 BOM，不然 Excel 會把中文讀成亂碼。
 */
final class LedgerCsv {
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final ZoneId TAIPEI = ZoneId.of("Asia/Taipei");
    /** 全形的也算，有些試算表會當成半形處理。 */
    private static final String FORMULA_START = "=+-@＝＋－＠\t\r\n";

    private LedgerCsv() {}

    static String write(List<Trade> trades) {
        StringBuilder b = new StringBuilder("\uFEFF");
        row(b, "編號", "幣", "策略", "市場", "方向", "進場時間 UTC", "進場時間 台北", "進場價", "數量",
                "名目 USDT", "進場時總資金", "風險%（減半後）", "目標盈虧比", "初始止損", "最後止損", "止損移動次數",
                "出場時間 UTC", "出場時間 台北", "出場價", "出場原因", "賺賠 USDT（含成本）", "R", "違規", "備註", "自己長抱");
        for (Trade t : trades) {
            StringBuilder marks = new StringBuilder();
            for (Violation v : t.violations) marks.append(marks.length() == 0 ? "" : ";").append(v.kind);
            BigDecimal pnl = t.pnl();
            Double r = t.r();
            boolean stop = !t.stops.isEmpty();
            row(b, safe(t.id), safe(t.symbol), t.strategy.name(), t.market.name(), t.direction.name(),
                    time(t.openedAt, ZoneOffset.UTC), time(t.openedAt, TAIPEI), num(t.entry), num(t.qty),
                    num(t.notional()), num(t.equity),
                    stop ? num(BigDecimal.valueOf(t.risk).movePointRight(2)) : "",
                    stop ? num(BigDecimal.valueOf(t.rewardRisk)) : "",
                    num(t.initialStop()), num(t.currentStop()), stop ? String.valueOf(t.stops.size() - 1) : "",
                    time(t.closedAt, ZoneOffset.UTC), time(t.closedAt, TAIPEI), num(t.exit),
                    t.isOpen() ? "" : t.exitReason.name(),
                    // 只有給人看的檔案才四捨五入
                    pnl == null ? "" : num(pnl.setScale(8, RoundingMode.HALF_EVEN)),
                    r == null ? "" : num(BigDecimal.valueOf(r).setScale(4, RoundingMode.HALF_EVEN)),
                    marks.toString(), safe(t.note), t.own ? "是" : "");
        }
        return b.toString();
    }

    private static String num(BigDecimal v) {
        if (v == null) return "";
        return v.signum() == 0 ? "0" : v.stripTrailingZeros().toPlainString();
    }

    private static String time(Long at, ZoneId zone) {
        return at == null ? "" : TIME.format(Instant.ofEpochMilli(at).atZone(zone));
    }

    /** 使用者打的字如果像公式，前面加一個單引號，試算表就不會執行它。前面的空白也要略過，有些軟體會先去空白。 */
    static String safe(String s) {
        int i = 0;
        while (i < s.length() && (s.charAt(i) == ' ' || s.charAt(i) == '\u3000')) i++;
        return i < s.length() && FORMULA_START.indexOf(s.charAt(i)) >= 0 ? "'" + s : s;
    }

    private static void row(StringBuilder b, String... cells) {
        for (int i = 0; i < cells.length; i++) {
            if (i > 0) b.append(',');
            String c = cells[i];
            boolean quote = c.indexOf(',') >= 0 || c.indexOf('"') >= 0 || c.indexOf('\n') >= 0 || c.indexOf('\r') >= 0;
            b.append(quote ? '"' + c.replace("\"", "\"\"") + '"' : c);
        }
        b.append("\r\n");
    }
}
