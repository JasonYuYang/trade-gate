package tw.tradegate;

import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ScrollView;

import java.util.function.IntConsumer;

/** 按住把手拖曳一列。放開時才回報新的位置；拖到上下邊緣會自動捲動。 */
final class Reorder implements View.OnTouchListener {
    private final ScrollView scroll;
    private final ViewGroup list;
    private final View row;
    private final Runnable start;
    /** 新的位置；取消或沒動是原本的位置。 */
    private final IntConsumer end;
    private int from, to, startScroll;
    private float startY, y;
    private boolean dragging;

    Reorder(ScrollView scroll, ViewGroup list, View row, Runnable start, IntConsumer end) {
        this.scroll = scroll;
        this.list = list;
        this.row = row;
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

    @Override
    public boolean onTouch(View v, MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                dragging = true;
                from = to = list.indexOfChild(row);
                startY = y = e.getRawY();
                startScroll = scroll.getScrollY();
                v.getParent().requestDisallowInterceptTouchEvent(true);
                row.setElevation(Ui.dp(v.getContext(), 6));
                row.setAlpha(0.9f);
                start.run();
                row.postOnAnimation(this::edge);
                return true;
            case MotionEvent.ACTION_MOVE:
                y = e.getRawY();
                move();
                return true;
            case MotionEvent.ACTION_UP:
                finish(to);
                v.performClick();
                return true;
            case MotionEvent.ACTION_CANCEL:
                finish(from);
                return true;
            default:
                return true;
        }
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
