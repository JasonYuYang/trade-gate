package tw.tradegate.core.data;

import static org.junit.Assert.*;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;

import tw.tradegate.core.Fakes;

public class BundledCalendarTest {
    /** 還沒下載過（例如第一次開就沒網路），用打包的那份；repo 裡那份檔要讀得懂。 */
    @Test
    public void bundledFileWorksBeforeTheFirstDownload() throws Exception {
        String text = new String(Files.readAllBytes(Path.of("../events.json")), StandardCharsets.UTF_8);
        CalendarStore s = new CalendarStore(new Fakes.MemoryKv(), text);
        assertEquals(0, s.fetchedAt()); // 還是要去下載
        long nfp = Instant.parse("2027-01-08T13:30:00Z").toEpochMilli();
        assertEquals(nfp, s.next(Instant.parse("2027-01-01T00:00:00Z").toEpochMilli()).at);
        assertTrue(s.eventWithin24h(nfp - 24 * 3_600_000L));
        assertFalse(s.eventWithin24h(nfp - 24 * 3_600_000L - 1));
        assertNull(new CalendarStore(new Fakes.MemoryKv(), "壞掉").calendar());
        assertNull(new CalendarStore(new Fakes.MemoryKv()).calendar());
    }
}
