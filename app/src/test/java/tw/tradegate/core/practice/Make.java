package tw.tradegate.core.practice;

import tw.tradegate.rules.Bar;
import tw.tradegate.rules.RuleConfig;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** 只給測試用：直接指定幣和日子出題，不經過隨機。 */
public final class Make {
    private Make() {}

    public static Session session(String symbol, List<Bar> bars, int day) {
        return new Session(symbol, bars, day);
    }

    /** 220 根 flat 之後接 tail，在 tail 的第一根出題。 */
    public static Session scene(String symbol, double flat, double... tail) {
        List<Bar> out = new ArrayList<>();
        double prev = flat;
        for (int i = 0; i < 220 + tail.length; i++) {
            double c = i < 220 ? flat : tail[i - 220];
            out.add(bar(i, prev, Math.max(prev, c), Math.min(prev, c), c));
            prev = c;
        }
        return session(symbol, out, 220);
    }

    public static Bar bar(int day, double open, double high, double low, double close) {
        return new Bar(day * RuleConfig.DAY_MS, open, high, low, close, (day + 1) * RuleConfig.DAY_MS - 1);
    }

    /** 固定歷史資料的最近 n 根。 */
    public static List<Bar> fixture(String symbol, int n) {
        List<Bar> out = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(
                Make.class.getResourceAsStream("/fixtures/" + symbol + "-1d.csv"), StandardCharsets.UTF_8))) {
            r.readLine();
            for (String line; (line = r.readLine()) != null; ) {
                String[] f = line.split(",");
                out.add(new Bar(Long.parseLong(f[0]), Double.parseDouble(f[1]), Double.parseDouble(f[2]),
                        Double.parseDouble(f[3]), Double.parseDouble(f[4]), Long.parseLong(f[5])));
            }
        } catch (IOException e) {
            throw new AssertionError(e);
        }
        return out.subList(Math.max(0, out.size() - n), out.size());
    }
}
