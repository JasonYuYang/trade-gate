package tw.tradegate.core.practice;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import tw.tradegate.rules.Bar;
import tw.tradegate.rules.RuleConfig;

/** 練習測試共用：假日線、固定歷史資料、把公開內容攤平成字串。 */
final class P {
    private P() {}

    static final long DAY = RuleConfig.DAY_MS;
    private static final Map<String, List<Bar>> CACHE = new TreeMap<>();

    static List<Bar> daily(double... closes) {
        List<Bar> out = new ArrayList<>();
        double prev = closes[0];
        for (int i = 0; i < closes.length; i++) {
            double c = closes[i];
            out.add(new Bar(i * DAY, prev, Math.max(prev, c), Math.min(prev, c), c, (i + 1) * DAY - 1));
            prev = c;
        }
        return out;
    }

    /** 220 根 100 之後接 tail；第 220 根是 tail 的第一根。 */
    static List<Bar> scene(double... tail) {
        double[] c = new double[220 + tail.length];
        Arrays.fill(c, 100);
        System.arraycopy(tail, 0, c, 220, tail.length);
        return daily(c);
    }

    static void range(List<Bar> bars, int i, double open, double high, double low) {
        Bar b = bars.get(i);
        bars.set(i, new Bar(b.openTime, open, high, low, b.close, b.closeTime));
    }

    static List<String[]> csv(String name) {
        List<String[]> rows = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(
                P.class.getResourceAsStream("/fixtures/" + name), StandardCharsets.UTF_8))) {
            r.readLine();
            for (String line; (line = r.readLine()) != null; ) rows.add(line.split(",", -1));
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
        return rows;
    }

    static List<Bar> fixture(String symbol) {
        return CACHE.computeIfAbsent(symbol, s -> {
            List<Bar> out = new ArrayList<>();
            for (String[] f : csv(s + "-1d.csv")) {
                out.add(new Bar(Long.parseLong(f[0]), Double.parseDouble(f[1]), Double.parseDouble(f[2]),
                        Double.parseDouble(f[3]), Double.parseDouble(f[4]), Long.parseLong(f[5])));
            }
            return out;
        });
    }

    /** 和手機上一樣：每個幣最近 1000 根。 */
    static Map<String, List<Bar>> phone() {
        Map<String, List<Bar>> m = new TreeMap<>();
        for (String s : RuleConfig.TESTED) {
            List<Bar> b = fixture(s);
            m.put(s, b.subList(b.size() - 1000, b.size()));
        }
        return m;
    }

    /** 把 from 之後的日線換成離譜但合法的價格。 */
    static List<Bar> garbageAfter(List<Bar> bars, int from) {
        List<Bar> out = new ArrayList<>(bars);
        for (int i = from + 1; i < out.size(); i++) {
            Bar b = out.get(i);
            out.set(i, new Bar(b.openTime, 5e6, 9e6, 1e-6, i % 2 == 0 ? 8e6 : 1e-5, b.closeTime));
        }
        return out;
    }

    /** 物件所有公開欄位的完整內容，用來比對兩份是不是一模一樣。 */
    static String dump(Object o) {
        if (o == null || o instanceof Number || o instanceof Boolean || o instanceof String || o instanceof Enum) {
            return String.valueOf(o);
        }
        StringBuilder sb = new StringBuilder();
        if (o instanceof Collection) {
            for (Object x : (Collection<?>) o) sb.append(dump(x)).append('\n');
            return sb.toString();
        }
        if (o.getClass().isArray()) {
            for (int i = 0; i < Array.getLength(o); i++) sb.append(dump(Array.get(o, i))).append(',');
            return sb.toString();
        }
        sb.append(o.getClass().getSimpleName()).append('{');
        for (Field f : o.getClass().getFields()) {
            if (Modifier.isStatic(f.getModifiers())) continue;
            try {
                sb.append(f.getName()).append('=').append(dump(f.get(o))).append(' ');
            } catch (IllegalAccessException e) {
                throw new AssertionError(e);
            }
        }
        return sb.append('}').toString();
    }
}
