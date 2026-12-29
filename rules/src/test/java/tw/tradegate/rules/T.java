package tw.tradegate.rules;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** 測試用的小工具：做假 K 棒、讀固定歷史資料。 */
final class T {
    private T() {}

    static final long DAY = RuleConfig.DAY_MS, H4 = RuleConfig.H4_MS, HOUR = RuleConfig.HOUR_MS;

    /** 從 UTC 第 0 天開始、一根接一根的 K 棒；最高最低就是開收的範圍。 */
    static List<Bar> series(long interval, double... closes) {
        List<Bar> out = new ArrayList<>();
        if (closes.length == 0) return out;
        double prev = closes[0];
        for (int i = 0; i < closes.length; i++) {
            double c = closes[i];
            out.add(new Bar(i * interval, prev, Math.max(prev, c), Math.min(prev, c), c, (i + 1) * interval - 1));
            prev = c;
        }
        return out;
    }

    static List<Bar> daily(double... closes) {
        return series(DAY, closes);
    }

    /** n 個 base，後面接 tail。 */
    static double[] flatThen(int n, double base, double... tail) {
        double[] out = new double[n + tail.length];
        java.util.Arrays.fill(out, 0, n, base);
        System.arraycopy(tail, 0, out, n, tail.length);
        return out;
    }

    /** 換掉某一根的最高最低（收盤不變）。 */
    static void range(List<Bar> bars, int i, double high, double low) {
        Bar b = bars.get(i);
        bars.set(i, new Bar(b.openTime, b.open, high, low, b.close, b.closeTime));
    }

    static List<String[]> csv(String name) {
        List<String[]> rows = new ArrayList<>();
        try (InputStream in = T.class.getResourceAsStream("/fixtures/" + name);
             BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            r.readLine();
            for (String line; (line = r.readLine()) != null; ) rows.add(line.split(",", -1));
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
        return rows;
    }

    static List<Bar> fixture(String symbol) {
        List<Bar> out = new ArrayList<>();
        for (String[] f : csv(symbol + "-1d.csv")) {
            out.add(new Bar(Long.parseLong(f[0]), Double.parseDouble(f[1]), Double.parseDouble(f[2]),
                    Double.parseDouble(f[3]), Double.parseDouble(f[4]), Long.parseLong(f[5])));
        }
        return out;
    }
}
