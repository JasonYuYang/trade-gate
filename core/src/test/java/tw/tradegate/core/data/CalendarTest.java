package tw.tradegate.core.data;

import static org.junit.Assert.*;

import org.junit.Test;

import tw.tradegate.core.Fakes;
import tw.tradegate.core.Http;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;

public class CalendarTest {
    static final long DAY = 86_400_000L;

    static long t(String s) {
        return Instant.parse(s).toEpochMilli();
    }

    /** 用 repo 裡真正的檔案。 */
    static String real() throws Exception {
        return Files.readString(Path.of("../events.json"));
    }

    @Test
    public void realFileAndWindowEdges() throws Exception {
        Calendar c = Calendar.parse(real());
        long nfp = t("2027-01-08T13:30:00Z");
        assertEquals(Calendar.Type.NFP, c.next(t("2026-12-30T00:00:00Z")).type);
        assertEquals(Boolean.TRUE, c.eventWithin24h(nfp - DAY));
        assertEquals(Boolean.FALSE, c.eventWithin24h(nfp - DAY - 1));
        assertEquals(Boolean.TRUE, c.eventWithin24h(nfp));
        assertEquals("已公布的不算", Boolean.FALSE, c.eventWithin24h(nfp + 1));
        assertEquals(Calendar.Type.CPI, c.next(nfp + 1).type);
    }

    @Test
    public void outsideCoverageIsUnknown() throws Exception {
        Calendar c = Calendar.parse(real());
        assertNull(c.eventWithin24h(t("2026-12-29T23:59:59Z")));
        assertEquals(Boolean.FALSE, c.eventWithin24h(t("2027-12-31T00:00:00Z")));
        assertNull("涵蓋範圍在 24 小時內結束", c.eventWithin24h(t("2027-12-31T00:00:00.001Z")));
        assertNull(c.next(t("2028-02-01T00:00:00Z")));
    }

    @Test
    public void oneBadEventRejectsTheWholeFile() throws Exception {
        for (String bad : new String[]{real().replaceFirst("NFP", "???"), real().replaceFirst("13:30", "25:30"),
                real().replace("\"version\": 1", "\"version\": 2"), real().replace("coversUntil", "x"), "[]", ""}) {
            BinanceTest.fails(ErrorKind.MALFORMED, () -> Calendar.parse(bad));
        }
    }

    @Test
    public void failedDownloadKeepsTheOldOne() throws Exception {
        Fakes.MemoryKv kv = new Fakes.MemoryKv();
        CalendarStore s = new CalendarStore(kv);
        long now = t("2026-12-30T01:00:00Z");
        assertNull(s.eventWithin24h(now));
        assertNull(s.next(now));
        assertTrue(s.due(now));
        String text = real();
        s.refresh(url -> new Http.Response(200, text), now);
        assertEquals(Boolean.FALSE, new CalendarStore(kv).eventWithin24h(now));
        BinanceTest.fails(ErrorKind.MALFORMED, () -> {
            s.refresh(url -> new Http.Response(200, "404"), now + DAY);
            return null;
        });
        assertEquals(now, s.fetchedAt());
        assertFalse(s.due(now + DAY - 1));
        assertTrue(s.due(now + DAY));
        assertNotNull(s.next(now));
        kv.put("calendar", "壞掉");
        assertNull(s.eventWithin24h(now));
    }
}
