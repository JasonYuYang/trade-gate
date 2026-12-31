package tw.tradegate.core;

import java.util.HashMap;
import java.util.Map;

/** 測試共用的假儲存與假時鐘。 */
public final class Fakes {
    private Fakes() {}

    public static final class MemoryKv implements Kv {
        public final Map<String, String> map = new HashMap<>();

        @Override
        public String get(String key) {
            return map.get(key);
        }

        @Override
        public void put(String key, String value) {
            if (value == null) map.remove(key);
            else map.put(key, value);
        }
    }

    public static final class FakeClock implements Clock {
        public long now;

        @Override
        public long now() {
            return now;
        }
    }
}
