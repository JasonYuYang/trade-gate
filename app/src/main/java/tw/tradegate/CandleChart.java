package tw.tradegate;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;
import android.util.TypedValue;
import android.view.View;

import tw.tradegate.core.practice.Candle;
import tw.tradegate.core.practice.Question;
import tw.tradegate.core.practice.Step;
import tw.tradegate.core.practice.Verdict;
import tw.tradegate.rules.MidTermReplay.Exit;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.ToDoubleFunction;

/**
 * 練習用的 K 線圖。只拿得到換算過、已經揭開的 K 棒。
 *
 * 漲空心、跌實心，不靠顏色也分得出來。固定顯示最近 121 根，播放時往左捲；最右邊留一格，畫下一天要掛的止損。
 */
final class CandleChart extends View {
    static final int BARS = Question.DAYS_BEFORE + 1;

    /** 圖上的每一種東西；圖例和圖用同一支畫筆。 */
    enum Mark { UP, DOWN, SMA, HIGH, LOW, ENTRY, STOP, EXIT }

    private List<Candle> all = Collections.emptyList();
    private List<Step> steps = Collections.emptyList();
    /** 有在播放的單；沒有是 null。 */
    private Verdict verdict;
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG), grid = new Paint(), surface = new Paint();

    CandleChart(Context c) {
        super(c);
        text.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 11, getResources().getDisplayMetrics()));
        text.setColor(c.getColor(R.color.sub));
        grid.setColor(c.getColor(R.color.line));
        grid.setStrokeWidth(Math.max(1, dp(0.5f)));
        surface.setColor(c.getColor(R.color.card));
    }

    /** @param verdict 還沒作答是 null */
    void show(List<Candle> question, Verdict verdict, List<Step> steps) {
        List<Candle> out = new ArrayList<>(question);
        for (Step s : steps) out.add(s.candle);
        all = out;
        this.steps = steps;
        this.verdict = verdict != null && !Double.isNaN(verdict.entry) ? verdict : null;
        invalidate();
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }

    private static Paint paint(Context c, Mark m) {
        float d = c.getResources().getDisplayMetrics().density;
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setStyle(m == Mark.DOWN ? Paint.Style.FILL_AND_STROKE : Paint.Style.STROKE);
        int color = R.color.ink;
        float width = 1.5f;
        switch (m) {
            case UP:
                color = R.color.up;
                width = 0.8f;
                break;
            case DOWN:
                color = R.color.down;
                width = 0.8f;
                break;
            case SMA:
                color = R.color.accent;
                width = 2;
                break;
            case HIGH:
                color = R.color.sub;
                p.setPathEffect(new DashPathEffect(new float[] {6 * d, 3 * d}, 0));
                break;
            case LOW:
                color = R.color.sub;
                p.setPathEffect(new DashPathEffect(new float[] {1.5f * d, 2.5f * d}, 0));
                break;
            case STOP:
                color = R.color.warn;
                width = 2.5f;
                break;
            default:
        }
        p.setColor(c.getColor(color));
        p.setStrokeWidth(width * d);
        return p;
    }

    private Paint paint(Mark m) {
        return paint(getContext(), m);
    }

    @Override
    protected void onMeasure(int w, int h) {
        // 字放大時多給高度，圖本身不會被座標文字吃掉
        int want = Math.round(dp(230) + text.getFontSpacing() * 1.5f);
        setMeasuredDimension(getDefaultSize(getSuggestedMinimumWidth(), w), resolveSize(want, h));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (all.isEmpty()) return;
        int from = Math.max(0, all.size() - BARS);
        List<Candle> seen = all.subList(from, all.size());

        ChartGeometry.Range range = new ChartGeometry.Range();
        for (Candle c : seen) range.add(c.low, c.high, c.sma200, c.high20, c.low20);
        if (verdict != null) {
            range.add(verdict.entry, verdict.stop);
            for (Step s : steps) if (s.candle.day >= seen.get(0).day) range.add(s.stopBefore, s.stopAfter, s.exitPrice);
        }
        float textH = text.getFontSpacing(), pad = dp(4);
        float bottom = getHeight() - textH - pad;
        // 先用全寬算刻度，才知道右邊要留多寬給數字
        float label = 0;
        for (double t : new ChartGeometry(0, 0, getWidth(), bottom, 1, range).ticks()) {
            label = Math.max(label, text.measureText(PracticeWords.tick(t)));
        }
        ChartGeometry g = new ChartGeometry(0, textH / 2, getWidth() - label - pad, bottom, seen.size() + 1, range);

        for (double t : g.ticks()) {
            float y = g.y(t);
            canvas.drawLine(g.left, y, g.right, y, grid);
            canvas.drawText(PracticeWords.tick(t), g.right + pad, y - (text.ascent() + text.descent()) / 2, text);
        }
        int save = canvas.save();
        // 右邊多留一點，最後一根上的出場記號才不會被切掉
        canvas.clipRect(g.left, 0, g.right + pad, g.bottom + dp(1));
        line(canvas, g, seen, c -> c.high20, paint(Mark.HIGH));
        line(canvas, g, seen, c -> c.low20, paint(Mark.LOW));
        candles(canvas, g, seen);
        line(canvas, g, seen, c -> c.sma200, paint(Mark.SMA));
        if (verdict != null) position(canvas, g, seen.get(0).day, seen.size());
        canvas.restoreToCount(save);
        days(canvas, g, seen);
    }

    private void candles(Canvas canvas, ChartGeometry g, List<Candle> seen) {
        Paint up = paint(Mark.UP), down = paint(Mark.DOWN);
        float half = g.half(dp(6));
        for (int i = 0; i < seen.size(); i++) {
            Candle c = seen.get(i);
            Paint p = c.close >= c.open ? up : down;
            candle(canvas, p, surface, g.x(i), half, g.y(c.high), g.y(Math.max(c.open, c.close)),
                    g.y(Math.min(c.open, c.close)), g.y(c.low));
        }
    }

    private static void candle(Canvas canvas, Paint p, Paint surface, float x, float half, float high, float top,
                               float bottom, float low) {
        canvas.drawLine(x, high, x, low, p);
        // 空心的先蓋掉影線和後面的虛線，才看得出是空的
        if (p.getStyle() == Paint.Style.STROKE) canvas.drawRect(x - half, top, x + half, bottom, surface);
        // 線寬算在實體裡面，相鄰兩根才不會黏在一起
        float in = p.getStrokeWidth() / 2;
        canvas.drawRect(x - half + in, top, x + half - in, bottom, p);
    }

    private static void line(Canvas canvas, ChartGeometry g, List<Candle> seen, ToDoubleFunction<Candle> value, Paint p) {
        Path path = new Path();
        boolean on = false;
        for (int i = 0; i < seen.size(); i++) {
            double v = value.applyAsDouble(seen.get(i));
            if (Double.isNaN(v)) {
                on = false;
                continue;
            }
            if (on) path.lineTo(g.x(i), g.y(v));
            else path.moveTo(g.x(i), g.y(v));
            on = true;
        }
        canvas.drawPath(path, p);
    }

    /** 進場、每天掛著的止損、出場。 */
    private void position(Canvas canvas, ChartGeometry g, int firstDay, int slots) {
        Path stop = new Path();
        int day0 = -firstDay;
        boolean on = false;
        for (Step s : steps) {
            int i = s.candle.day - firstDay;
            if (i < 0) continue;
            on = step(stop, g, i, s.stopBefore, on);
        }
        Step last = steps.isEmpty() ? null : steps.get(steps.size() - 1);
        if (last == null || last.exit == Exit.OPEN) step(stop, g, slots, last == null ? verdict.stop : last.stopAfter, on);
        canvas.drawPath(stop, paint(Mark.STOP));

        Paint p = paint(Mark.ENTRY), fill = surface;
        float y = g.y(verdict.entry), r = dp(4);
        float x = day0 < 0 ? g.left : g.x(day0);
        p.setStrokeWidth(dp(1));
        canvas.drawLine(x, y, g.right, y, p);
        if (day0 >= 0) {
            p.setStrokeWidth(dp(2));
            canvas.drawCircle(x, y, r, fill);
            canvas.drawCircle(x, y, r, p);
        }
        if (last != null && last.exit != Exit.OPEN) cross(canvas, g.x(slots - 1), g.y(last.exitPrice), r, paint(Mark.EXIT));
    }

    private static boolean step(Path path, ChartGeometry g, int i, double v, boolean on) {
        if (on) path.lineTo(g.slotStart(i), g.y(v));
        else path.moveTo(g.slotStart(i), g.y(v));
        path.lineTo(g.slotStart(i + 1), g.y(v));
        return true;
    }

    private static void cross(Canvas canvas, float x, float y, float r, Paint p) {
        p.setStrokeWidth(r / 2);
        canvas.drawLine(x - r, y - r, x + r, y + r, p);
        canvas.drawLine(x - r, y + r, x + r, y - r, p);
    }

    /** 橫軸只寫相對天數；放不下的就不寫。 */
    private void days(Canvas canvas, ChartGeometry g, List<Candle> seen) {
        int last = seen.size() - 1;
        float y = getHeight() - text.descent(), gap = dp(8);
        String a = PracticeWords.day(seen.get(0).day), b = PracticeWords.day(seen.get(last).day);
        float aEnd = g.left + text.measureText(a), bStart = g.right - text.measureText(b);
        canvas.drawText(b, bStart, y, text);
        if (aEnd + gap > bStart) return;
        canvas.drawText(a, g.left, y, text);
        int zero = -seen.get(0).day;
        if (zero <= 0 || zero >= last) return;
        String s = PracticeWords.day(0);
        float w = text.measureText(s), x = g.x(zero) - w / 2;
        if (x > aEnd + gap && x + w + gap < bStart) canvas.drawText(s, x, y, text);
    }

    /** 圖例裡的小圖，和圖上同一種畫法。 */
    static final class Key extends Drawable {
        private final Mark mark;
        private final Paint paint, surface = new Paint();
        private final float d;

        Key(Context c, Mark mark) {
            this.mark = mark;
            paint = paint(c, mark);
            surface.setColor(c.getColor(R.color.card));
            d = c.getResources().getDisplayMetrics().density;
            setBounds(0, 0, getIntrinsicWidth(), getIntrinsicHeight());
        }

        @Override
        public void draw(Canvas canvas) {
            float x = getBounds().exactCenterX(), y = getBounds().exactCenterY(), r = 4 * d;
            switch (mark) {
                case UP:
                case DOWN:
                    candle(canvas, paint, surface, x, r, y - 8 * d, y - 5 * d, y + 5 * d, y + 8 * d);
                    break;
                case ENTRY:
                    canvas.drawLine(x, y, getBounds().right, y, paint);
                    canvas.drawCircle(x, y, r, surface);
                    canvas.drawCircle(x, y, r, paint);
                    break;
                case EXIT:
                    cross(canvas, x, y, r, paint);
                    break;
                default:
                    canvas.drawLine(getBounds().left, y, getBounds().right, y, paint);
            }
        }

        @Override
        public int getIntrinsicWidth() {
            return Math.round(24 * d);
        }

        @Override
        public int getIntrinsicHeight() {
            return Math.round(18 * d);
        }

        @Override
        public void setAlpha(int alpha) {
        }

        @Override
        public void setColorFilter(ColorFilter f) {
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }
}
