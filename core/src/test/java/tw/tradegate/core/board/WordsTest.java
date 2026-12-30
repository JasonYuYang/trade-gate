package tw.tradegate.core.board;

import static org.junit.Assert.*;

import org.junit.Test;

import tw.tradegate.core.Fakes;

import java.time.Instant;
import java.time.ZoneId;

public class WordsTest {
    static final ZoneId TPE = ZoneId.of("Asia/Taipei");

    static long at(String iso) {
        return Instant.parse(iso).toEpochMilli();
    }

    @Test
    public void numbers() {
        assertEquals("50,000", Words.price(50_000));
        assertEquals("3,412.6", Words.price(3412.56));
        assertEquals("180", Words.price(179.995));
        assertEquals("0.12346", Words.price(0.123456));
        assertEquals("0.000012346", Words.price(0.0000123456));
        assertEquals("—", Words.price(Double.NaN));
        assertEquals("0.5%", Words.percent(0.005));
        assertEquals("98.56", Words.usdt(98.56));
        assertEquals("0", Words.usdt(-0.001));
    }

    @Test
    public void timesNotTodayCarryTheDate() {
        long now = at("2026-12-30T01:00:00Z");
        assertEquals("08:02", Words.time(at("2026-12-30T00:02:00Z"), now, TPE));
        assertEquals("12/29 23:59", Words.time(at("2026-12-29T15:59:00Z"), now, TPE));
    }

    @Test
    public void scheduleIsTaipeiMorningNoonAndEvening() {
        assertEquals(at("2026-12-30T00:01:00Z"), Schedule.next(at("2026-12-29T12:01:00Z")));
        assertEquals(at("2026-12-30T04:01:00Z"), Schedule.next(at("2026-12-30T00:01:00Z")));
        assertEquals(at("2026-12-30T12:01:00Z"), Schedule.next(at("2026-12-30T08:01:00Z")));
        assertEquals(at("2026-12-30T00:01:00Z"), Schedule.next(at("2026-12-30T00:00:59Z")));
    }

    @Test
    public void busyExpiresAndOldRunsDoNotClearNewOnes() {
        Busy b = new Busy(new Fakes.MemoryKv());
        assertEquals(Busy.State.IDLE, b.state(0, 1));
        long first = b.begin(1000, 1), second = b.begin(2000, 1);
        b.done(first);
        assertEquals(Busy.State.BUSY, b.state(3000, 1));
        assertEquals(Busy.State.TIMED_OUT, b.state(2000 + Busy.LIMIT_MS, 1));
        assertEquals("重開機後不算還在更新", Busy.State.TIMED_OUT, b.state(2500, 2));
        b.done(second);
        assertEquals(Busy.State.IDLE, b.state(3000, 1));
    }
}
