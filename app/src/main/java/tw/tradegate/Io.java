package tw.tradegate;

import android.app.Activity;
import android.content.Context;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** 背景工作。讀寫手機儲存照順序一個一個做：先存再算，結果才不會前後顛倒。 */
final class Io {
    static final String SAVE_FAILED = "手機存不進去，可能是空間滿了。這次的改動沒有存。";
    static final ExecutorService STORE = Executors.newSingleThreadExecutor(r -> new Thread(r, "store"));
    static final ExecutorService NET = Executors.newSingleThreadExecutor(r -> new Thread(r, "net"));
    private static final ExecutorService DRAW = Executors.newSingleThreadExecutor(r -> new Thread(r, "draw"));
    private static final AtomicBoolean DRAW_QUEUED = new AtomicBoolean();

    private Io() {}

    /** 照順序在背景做，做完回主執行緒；頁面已關就不回呼。讀寫失敗時呼叫 failed。 */
    static <T> void run(Activity a, Supplier<T> work, Consumer<T> then, Runnable failed) {
        STORE.execute(() -> {
            T v;
            try {
                v = work.get();
            } catch (RuntimeException e) {
                android.util.Log.w("trade-gate", "storage failed", e);
                a.runOnUiThread(() -> {
                    if (!a.isDestroyed()) failed.run();
                });
                return;
            }
            a.runOnUiThread(() -> {
                if (!a.isDestroyed()) then.accept(v);
            });
        });
    }

    /** 重畫小工具和開著的畫面。連按好幾下只多畫一次。 */
    static void redraw(Context context) {
        Context c = context.getApplicationContext();
        if (DRAW_QUEUED.getAndSet(true)) return;
        DRAW.execute(() -> {
            DRAW_QUEUED.set(false);
            Updates.redraw(c);
        });
    }
}
