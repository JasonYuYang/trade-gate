package tw.tradegate;

import static org.junit.Assert.*;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import tw.tradegate.core.data.Binance;
import tw.tradegate.core.data.ErrorKind;
import tw.tradegate.core.watch.AddCheck;
import tw.tradegate.core.watch.Watchlist;

import java.util.ArrayList;
import java.util.List;

@RunWith(RobolectricTestRunner.class)
public class CoinsTextTest {
    @Test public void searchStates() {
        assertTrue(CoinsText.search("", true, null, 0, 0).message().contains("正在讀"));
        CoinsText.Search off = CoinsText.search("sol", false, ErrorKind.OFFLINE, 0, 0);
        assertTrue(off.message(), off.message().contains("連不上幣安") && off.retry() && off.warning());
        CoinsText.Search old = CoinsText.search("sol", false, ErrorKind.OFFLINE, 500, 2);
        assertTrue(old.message(), old.message().contains("上次的") && old.message().contains("找到 2 個") && old.retry());
        assertTrue(CoinsText.search(" ", false, null, 500, 0).message().startsWith("輸入"));
        assertTrue(CoinsText.search("zzz", false, null, 500, 0).message().contains("找不到「zzz」"));
        assertTrue(CoinsText.search("a", false, null, 500, 90).message().contains("先列 20 個"));
        // 手上有舊名單時，邊讀新的邊可以搜尋
        assertTrue(CoinsText.search("sol", true, null, 500, 2).message().contains("找到 2 個"));
    }

    @Test public void candidatesAge() {
        long day = CoinsText.CANDIDATES_MS;
        assertTrue(CoinsText.candidatesDue(0, 100, 100));
        assertFalse(CoinsText.candidatesDue(5, 100, 100 + day - 1));
        assertTrue(CoinsText.candidatesDue(5, 100, 100 + day));
        assertTrue("時鐘被往回調", CoinsText.candidatesDue(5, 100, 99));
        assertTrue("沒有記錄時間", CoinsText.candidatesDue(5, 0, FakeMarket.NOW));
    }

    private static String check(FakeMarket m, String symbol, List<String> mine) {
        return String.join("\n", CoinsText.verdict(new AddCheck(new Binance(m), m.app.store).check(symbol, mine)));
    }

    @Test public void everyVerdictIsExplained() {
        FakeMarket m = new FakeMarket();
        m.history.put("PENGUUSDT", 120);
        String warn = check(m, "PEPEUSDT", List.of());
        assertTrue(warn, warn.contains("可以加入，但") && warn.contains("300,000 USDT") && warn.contains("沒有回測"));
        assertTrue(check(m, "PENGUUSDT", List.of()).contains("還差 80 天"));
        assertEquals("SOL 可以加入。", check(m, "SOLUSDT", List.of()));
        assertTrue(check(m, "USDCUSDT", List.of()).contains("穩定幣"));
        assertTrue(check(m, "NOPEUSDT", List.of()).contains("沒有正在交易"));
        assertTrue(check(m, "SOLUSDT", List.of("SOLUSDT")).contains("已在清單"));
        List<String> full = new ArrayList<>();
        for (int i = 0; i < 20; i++) full.add("A" + i + "USDT");
        String f = check(m, "SOLUSDT", full);
        assertTrue(f, f.contains("最多 20 個") && f.contains("分別下載資料"));
        m.offline = true;
        assertTrue(check(m, "SOLUSDT", List.of()).contains("沒檢查過不能加入"));
        for (AddCheck.Kind k : AddCheck.Kind.values()) assertNotNull(k);
        assertTrue(CoinsText.changed(Watchlist.Change.HELD, "SOLUSDT").contains("還有沒結束的模擬單"));
    }

    @Test public void dropPosition() {
        int[] tops = {0, 100, 300, 400}, heights = {100, 200, 100, 100};
        assertEquals(0, Reorder.target(tops, heights, 0, 0));
        assertEquals(0, Reorder.target(tops, heights, 0, 149));
        assertEquals(1, Reorder.target(tops, heights, 0, 151));
        assertEquals(3, Reorder.target(tops, heights, 0, 9999));
        assertEquals(0, Reorder.target(tops, heights, 3, -9999));
        assertEquals(2, Reorder.target(tops, heights, 3, -101));
    }
}
