package tw.tradegate;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;

import tw.tradegate.core.data.Candle;
import tw.tradegate.rules.RuleConfig;

import java.util.List;
import java.util.Locale;

/** 近 30 天的日線收盤走勢，只給人看，規則不用它。 */
record Trend(double[] closes) {
    static final int DAYS = 30;
    /** 圖的大小（dp）。版面檔裡的 spark 要一樣大。 */
    static final int W = 48, H = 22;

    /** 不足 30 天或中間有缺就不畫，回 null。 */
    static Trend of(List<Candle> daily) {
        if (daily == null || daily.size() <= DAYS) return null;
        List<Candle> last = daily.subList(daily.size() - DAYS - 1, daily.size());
        if (last.get(DAYS).bar.openTime - last.get(0).bar.openTime != DAYS * RuleConfig.DAY_MS) return null;
        double[] out = new double[last.size()];
        for (int i = 0; i < out.length; i++) out[i] = last.get(i).bar.close;
        return out[0] > 0 ? new Trend(out) : null;
    }

    double change() {
        return closes[closes.length - 1] / closes[0] - 1;
    }

    boolean up() {
        return change() >= 0;
    }

    /** 例如 +5.2%。 */
    String words() {
        String s = String.format(Locale.US, "%+.1f%%", change() * 100);
        return s.equals("-0.0%") || s.equals("+0.0%") ? "0.0%" : s.replace('-', '−');
    }

    /** 只有形狀，顏色由版面的 tint 決定，切換深淺色才會跟著變；每點 1 byte，20 個幣也不會太大。 */
    Bitmap draw(float density) {
        int w = Math.round(W * density), h = Math.round(H * density);
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ALPHA_8);
        double min = Double.MAX_VALUE, max = -Double.MAX_VALUE;
        for (double v : closes) {
            min = Math.min(min, v);
            max = Math.max(max, v);
        }
        float pad = 1.5f * density;
        Path path = new Path();
        for (int i = 0; i < closes.length; i++) {
            float x = pad + (w - 2 * pad) * i / (closes.length - 1);
            float y = (float) (h - pad - (h - 2 * pad) * (max > min ? (closes[i] - min) / (max - min) : 0.5));
            if (i == 0) path.moveTo(x, y);
            else path.lineTo(x, y);
        }
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1.5f * density);
        p.setStrokeJoin(Paint.Join.ROUND);
        p.setStrokeCap(Paint.Cap.ROUND);
        new Canvas(b).drawPath(path, p);
        return b;
    }
}
