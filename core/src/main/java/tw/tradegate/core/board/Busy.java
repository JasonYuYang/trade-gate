package tw.tradegate.core.board;

import tw.tradegate.core.Kv;

/**
 * 「更新中」。行程可能在更新到一半時被系統關掉，所以要有期限：過期就當成失敗，不會一直轉。
 * 用開機後經過的時間算，改手機時鐘不影響。
 */
public final class Busy {
    public static final long LIMIT_MS = 60_000;
    private static final Object LOCK = new Object();
    private static final String KEY = "busy";

    public enum State { IDLE, BUSY, TIMED_OUT }

    private final Kv kv;

    public Busy(Kv kv) {
        this.kv = kv;
    }

    /**
     * @param elapsed 開機後經過的毫秒
     * @param boot    第幾次開機；重開機後舊的一律算過期
     * @return 代號，交給 done()
     */
    public long begin(long elapsed, long boot) {
        synchronized (LOCK) {
            long[] old = read();
            long id = old == null ? 1 : old[0] + 1;
            kv.put(KEY, id + "," + (elapsed + LIMIT_MS) + "," + boot + ",1");
            return id;
        }
    }

    /** 這次更新結束了。之後又有新的更新開始時，不會把新的拿掉。 */
    public void done(long id) {
        synchronized (LOCK) {
            long[] v = read();
            if (v != null && v[0] == id) kv.put(KEY, id + ",0,0,0");
        }
    }

    public State state(long elapsed, long boot) {
        long[] v = read();
        if (v == null || v[3] == 0) return State.IDLE;
        long left = v[1] - elapsed;
        return v[2] == boot && left > 0 && left <= LIMIT_MS ? State.BUSY : State.TIMED_OUT;
    }

    private long[] read() {
        String s = kv.get(KEY);
        if (s == null) return null;
        String[] p = s.split(",");
        if (p.length != 4) return null;
        try {
            return new long[] {Long.parseLong(p[0]), Long.parseLong(p[1]), Long.parseLong(p[2]), Long.parseLong(p[3])};
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
