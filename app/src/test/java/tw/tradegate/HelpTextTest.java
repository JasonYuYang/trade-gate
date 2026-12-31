package tw.tradegate;

import static org.junit.Assert.*;

import org.junit.Test;

import tw.tradegate.rules.RuleConfig;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

public class HelpTextTest {
    private static String read(Path p) throws IOException {
        return new String(Files.readAllBytes(p), java.nio.charset.StandardCharsets.UTF_8);
    }

    private static String all() {
        StringBuilder b = new StringBuilder();
        for (HelpText.Section s : HelpText.ALL) {
            b.append(s.title()).append('\n');
            for (String l : s.lines()) b.append(l).append('\n');
            for (List<String> r : s.table()) b.append(String.join("｜", r)).append('\n');
        }
        return b.toString();
    }

    /** 直接拿規格原文逐句比對，規格改了這裡就會失敗。 */
    @Test public void everyHonestNumberFromTheSpec() throws IOException {
        String spec = read(Path.of("../docs/spec.md"));
        String part = spec.substring(spec.indexOf("## 必須誠實顯示"), spec.indexOf("## 測試與驗收"));
        List<String> want = new ArrayList<>();
        for (String l : part.split("\n")) {
            if (l.startsWith("- ") && !l.startsWith("- 規則數字")) want.add(l.substring(2).replace("本文件", "本規則"));
            else if (l.startsWith("| ") && !l.contains("---")) {
                want.add(l.substring(2, l.lastIndexOf(" |")).replace(" | ", "｜"));
            }
        }
        assertEquals("7 句加表格 5 列", 12, want.size());
        String text = all();
        for (String w : want) assertTrue(w, text.contains(w));
        for (String l : spec.split("\n")) if (l.startsWith("盈虧比的現實檢查")) assertTrue(text.contains(l));
        assertTrue(text.contains(RuleConfig.VERSION));
    }

    @Test public void limitsAreStated() {
        String t = all();
        for (String s : new String[] {"不是投資建議", "省電", "強制停止", "不保證準時", "未取得", "0.26%", "0.16%", "估算",
                "data-api.binance.vision", "fapi.binance.com", "交易所掛好止損單"}) assertTrue(s, t.contains(s));
    }

    @Test public void forbiddenWordsAreNowhere() throws IOException {
        for (String dir : new String[] {"src/main", "../core/src/main", "../rules/src/main"}) {
            try (Stream<Path> files = Files.walk(Path.of(dir))) {
                for (Path p : files.filter(Files::isRegularFile).toList()) {
                    String s = read(p);
                    for (String w : new String[] {"推薦", "必賺", "勝率高"}) assertFalse(p + " " + w, s.contains(w));
                }
            }
        }
    }
}
