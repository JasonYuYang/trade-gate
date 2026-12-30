package tw.tradegate;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import tw.tradegate.core.practice.Choice;
import tw.tradegate.core.practice.Make;
import tw.tradegate.core.practice.Reason;
import tw.tradegate.core.practice.Reveal;
import tw.tradegate.core.practice.Session;
import tw.tradegate.core.practice.Verdict;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

public class PracticeWordsTest {
    private static final String[] FORBIDDEN = {"推薦", "必賺", "勝率高"};

    private static List<String> reasons(Verdict v) {
        List<String> out = new ArrayList<>();
        for (Reason r : v.reasons) out.add(PracticeWords.reason(r));
        return out;
    }

    /** 每一種理由都用真的題目產生，句子要對，數字也要對。 */
    @Test
    public void everyReasonHasWords() {
        Map<Reason.Code, String> said = new EnumMap<>(Reason.Code.class);
        Session[] all = {
                Make.scene("BTCUSDT", 100, 110), Make.scene("BTCUSDT", 100, 90), Make.scene("BTCUSDT", 100, 100),
                Make.scene("BTCUSDT", 100, 100.5), Make.scene("SOLUSDT", 100, 90), notAtHigh(), notAtLow(),
        };
        for (Session s : all) {
            Verdict v = s.answer(Choice.NONE);
            for (Reason r : v.reasons) said.putIfAbsent(r.code, PracticeWords.reason(r));
        }
        Map<Reason.Code, String> want = new EnumMap<>(Reason.Code.class);
        want.put(Reason.Code.ABOVE_SMA, "收盤 110.00 高於 200 日均線 100.05，只看做多。");
        want.put(Reason.Code.BELOW_SMA, "收盤 90.00 低於 200 日均線 99.95，只看做空。");
        want.put(Reason.Code.AT_SMA, "收盤 100.00 剛好等於 200 日均線 100.00，兩邊都不開。");
        want.put(Reason.Code.AT_20D_HIGH, "收盤 110.00 到了 20 日最高收盤 110.00，是做多訊號。");
        want.put(Reason.Code.NOT_AT_20D_HIGH, "收盤 105.00 還沒到 20 日最高收盤 110.00，沒有做多訊號。");
        want.put(Reason.Code.AT_20D_LOW, "收盤 90.00 到了 20 日最低收盤 90.00，是做空訊號。");
        want.put(Reason.Code.NOT_AT_20D_LOW, "收盤 95.00 還沒到 20 日最低收盤 90.00，沒有做空訊號。");
        want.put(Reason.Code.STOP_DISTANCE_OK, "止損距離 4.55%，沒有低於下限 0.5%。");
        want.put(Reason.Code.STOP_TOO_CLOSE, "止損距離 0.25%，低於下限 0.5%，不開。");
        want.put(Reason.Code.ALT_NOT_SHORTED, "山寨幣不做空，所以不開。");
        assertEquals("每個代碼都要有", Reason.Code.values().length, want.size());
        for (Reason.Code c : Reason.Code.values()) assertEquals(plain(want.get(c)), said.get(c));
    }

    /** 上面為了好讀寫了兩位小數；真正的寫法不補零。 */
    private static String plain(String s) {
        return s.replace(".00", "");
    }

    private static Session notAtHigh() {
        return after(110, 105);
    }

    private static Session notAtLow() {
        return after(90, 95);
    }

    private static Session after(double a, double b) {
        List<tw.tradegate.rules.Bar> bars = new ArrayList<>();
        for (int i = 0; i < 230; i++) {
            double c = i < 220 ? 100 : i < 222 ? a : b;
            bars.add(Make.bar(i, c, c, c, c));
        }
        return Make.session("BTCUSDT", bars, 222);
    }

    @Test
    public void closeNumbersStayDifferent() {
        assertEquals("0.499999%", PracticeWords.apart(0.00499999, 0.005, tw.tradegate.core.board.Words::percent, 100, "%"));
        String a = PracticeWords.apart(123.4512, 123.4489, tw.tradegate.core.board.Words::price, 1, "");
        assertEquals("123.451", a);
    }

    @Test
    public void playSaysWhichTradeAndWhyNot() {
        assertEquals("你和規則都做多：用收盤 110 進場，止損 105。",
                PracticeWords.play(Make.scene("BTCUSDT", 100, 110, 111).answer(Choice.LONG)));
        assertEquals("你選做空，但止損會落在現價錯的一邊，掛不出去。接下來播放規則的做多：用收盤 110 進場，止損 105。",
                PracticeWords.play(Make.scene("BTCUSDT", 100, 110, 111).answer(Choice.SHORT)));
        assertEquals("接下來播放規則的做空：用收盤 90 進場，止損 95。",
                PracticeWords.play(Make.scene("BTCUSDT", 100, 90, 89).answer(Choice.NONE)));
        assertEquals("規則不開，接下來播放你選的做空：用收盤 90 進場，止損 95。",
                PracticeWords.play(Make.scene("SOLUSDT", 100, 90, 89).answer(Choice.SHORT)));
        assertEquals("你選做多，但止損離現價太近，不能播放。這題沒有單可以播放。",
                PracticeWords.play(Make.scene("BTCUSDT", 100, 100.5, 101).answer(Choice.LONG)));
        assertEquals("不符合規則：你選不開，規則是做空",
                PracticeWords.verdict(Make.scene("BTCUSDT", 100, 90, 89).answer(Choice.NONE)));
    }

    @Test
    public void stopIsAnnounced() {
        Session s = Make.scene("BTCUSDT", 100, 110, 120, 104);
        s.answer(Choice.LONG);
        assertEquals("第 1 天：收盤 120。止損移到 110。", PracticeWords.step(s.step()));
        tw.tradegate.core.practice.Step last = s.step();
        assertEquals("第 2 天：收盤 104。盤中碰到止損 110，出場。", PracticeWords.step(last));
        assertEquals("第 2 天：盤中碰到止損，出場。", PracticeWords.ended(last));

        List<tw.tradegate.rules.Bar> bars = new ArrayList<>();
        for (int i = 0; i < 220; i++) bars.add(Make.bar(i, 100, 100, 100, 100));
        bars.add(Make.bar(220, 100, 110, 100, 110));
        bars.add(Make.bar(221, 101, 102, 100, 101));
        s = Make.session("BTCUSDT", bars, 220);
        s.answer(Choice.LONG);
        assertEquals("第 1 天：收盤 101。開盤就越過止損 105，用開盤價 101 出場。", PracticeWords.step(s.step()));
    }

    @Test
    public void resultsSayEstimateAndDirection() {
        Session s = Make.scene("BTCUSDT", 100, 110, 120);
        Verdict v = s.answer(Choice.LONG);
        s.step();
        Reveal r = s.reveal();
        assertTrue(PracticeWords.yours(r, v), PracticeWords.yours(r, v).matches("做多，賺 1\\.\\d\\d 倍風險（估算）"));
        assertEquals("BTC（主流幣）", PracticeWords.coin(r));
        assertEquals("1970/8/9", PracticeWords.date(r.decisionTime));

        s = Make.scene("BTCUSDT", 100, 100, 101);
        v = s.answer(Choice.NONE);
        assertEquals("沒有開單，不賺不賠", PracticeWords.yours(s.reveal(), v));
        assertEquals("沒有開單，不賺不賠", PracticeWords.rules(s.reveal()));

        s = Make.scene("BTCUSDT", 100, 100.5, 101);
        v = s.answer(Choice.LONG);
        assertEquals("這筆掛不出止損，不計算", PracticeWords.yours(s.reveal(), v));

        assertEquals("賺 1.50 倍風險", PracticeWords.result(1.5));
        assertEquals("賠 1.05 倍風險", PracticeWords.result(-1.049));
        assertEquals("不賺不賠", PracticeWords.result(-0.001));
    }

    @Test
    public void chartCanBeReadWithoutSeeingIt() {
        Session s = Make.scene("BTCUSDT", 100, 110, 120);
        assertEquals("日 K 線圖，目前到出題日。收盤 110。200 日均線 100.05。20 日最高收盤 110。20 日最低收盤 100。",
                PracticeWords.chart(s.question().candles, null, s.steps()));
        Verdict v = s.answer(Choice.LONG);
        s.step();
        String t = PracticeWords.chart(s.question().candles, v, s.steps());
        assertTrue(t, t.startsWith("日 K 線圖，目前到第 1 天。收盤 120。") && t.endsWith("進場 110。止損 110。"));
    }

    @Test
    public void noForbiddenWords() throws Exception {
        for (String f : new String[] {"PracticeWords", "PracticeActivity", "PracticeGame", "CandleChart"}) {
            String src = new String(java.nio.file.Files.readAllBytes(
                    java.nio.file.Paths.get("src/main/java/tw/tradegate/" + f + ".java")), java.nio.charset.StandardCharsets.UTF_8);
            for (String w : FORBIDDEN) assertFalse(f + w, src.contains(w));
        }
    }
}
