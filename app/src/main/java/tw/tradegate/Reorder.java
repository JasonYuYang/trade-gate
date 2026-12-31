package tw.tradegate;

import android.annotation.SuppressLint;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.ScrollView;

import java.util.function.IntConsumer;

/** 拖曳一列：按住整列一下再拖，或直接拖把手。放開時才回報新的位置；拖到上下邊緣會自動捲動。 */
final class Reorder implements View.OnTouchListener {
    private final ScrollView scroll;
    private final ViewGroup list;
    private final View row;
    /** 整列要先按住一下，才不會和捲動搞混；把手一碰就能拖。 */
    private final boolean hold;
    private final Runnable begin = this::begin;
    private final Runnable start;
    /** 新的位置；取消或沒動是原本的位置。 */
    private final IntConsumer end;
    private int from, to, startScroll;
    private float startY, y;
    private boolean dragging;

    Reorder(ScrollView scroll, ViewGroup list, View row, boolean hold, Runnable start, IntConsumer end) {
        this.scroll = scroll;
        this.list = list;
        this.row = row;
        this.hold = hold;
        this.start = start;
        this.end = end;
    }

    /**
     * 放開時該排第幾：上面有幾列的中線比它高。
     *
     * @param tops    每一列原本的上緣
     * @param heights 每一列的高度
     * @param delta   被拖的那列移動了多少
     */
    static int target(int[] tops, int[] heights, int from, float delta) {
        float center = tops[from] + heights[from] / 2f + delta;
        int n = 0;
        for (int i = 0; i < tops.length; i++) if (i != from && tops[i] + heights[i] / 2f < center) n++;
        return n;
    }

    @SuppressLint("ClickableViewAccessibility") // 這裡沒有點擊動作；報讀時用上移、下移
    @Override
    public boolean onTouch(View v, MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                startY = y = e.getRawY();
                if (hold) v.postDelayed(begin, ViewConfiguration.getLongPressTimeout());
                else begin();
                return true;
            case MotionEvent.ACTION_MOVE:
                y = e.getRawY();
                if (dragging) move();
                else if (Math.abs(y - startY) > ViewConfiguration.get(v.getContext()).getScaledTouchSlop()) {
                    v.removeCallbacks(begin); // 是要捲動，不是要拖
                }
                return true;
            case MotionEvent.ACTION_UP:
                v.removeCallbacks(begin);
                if (dragging) finish(to);
                return true;
            case MotionEvent.ACTION_CANCEL:
                v.removeCallbacks(begin);
                if (dragging) finish(from);
                return true;
            default:
                return true;
        }
    }

    private void begin() {
        from = to = list.indexOfChild(row);
        if (from < 0) return; // 等的時候清單重畫了
        dragging = true;
        startY = y;
        startScroll = scroll.getScrollY();
        row.getParent().requestDisallowInterceptTouchEvent(true);
        row.setElevation(Ui.dp(row.getContext(), 6));
        row.setAlpha(0.9f);
        if (hold) row.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        start.run();
        row.postOnAnimation(this::edge);
    }

    private void move() {
        int n = list.getChildCount();
        int[] tops = new int[n], heights = new int[n];
        for (int i = 0; i < n; i++) {
            tops[i] = list.getChildAt(i).getTop();
            heights[i] = list.getChildAt(i).getHeight();
        }
        float delta = y - startY + scroll.getScrollY() - startScroll;
        delta = Math.max(-tops[from], Math.min(delta, tops[n - 1] + heights[n - 1] - tops[from] - heights[from]));
        row.setTranslationY(delta);
        to = target(tops, heights, from, delta);
        for (int i = 0; i < n; i++) {
            if (i == from) continue;
            float shift = i > from && i <= to ? -heights[from] : i < from && i >= to ? heights[from] : 0;
            list.getChildAt(i).setTranslationY(shift);
        }
    }

    /** 手指停在上下邊緣時一直捲。 */
    private void edge() {
        if (!dragging) return;
        int[] at = new int[2];
        scroll.getLocationOnScreen(at);
        int zone = Ui.dp(row.getContext(), 56), step = Ui.dp(row.getContext(), 6);
        int by = y < at[1] + zone ? -step : y > at[1] + scroll.getHeight() - zone ? step : 0;
        if (by != 0 && y != startY) {
            scroll.scrollBy(0, by);
            move();
        }
        row.postOnAnimation(this::edge);
    }

    private void finish(int index) {
        dragging = false;
        for (int i = 0; i < list.getChildCount(); i++) list.getChildAt(i).setTranslationY(0);
        row.setElevation(0);
        row.setAlpha(1);
        end.accept(index);
    }
}
