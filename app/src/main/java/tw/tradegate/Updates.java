package tw.tradegate;

import android.app.ActivityManager;
import android.app.AlarmManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PersistableBundle;

import tw.tradegate.core.board.Busy;
import tw.tradegate.core.board.Schedule;
import tw.tradegate.core.data.CoinStore;
import tw.tradegate.core.data.Refresher;

import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;

/**
 * 什麼時候更新、怎麼更新。
 *
 * Android 不保證準時：省電模式會把鬧鐘延後，背景受限制時鬧鐘和工作都不會跑。
 * 所以除了固定時間的鬧鐘，還有每小時一次的週期工作補漏；重複更新很便宜，沒有新的收盤就不會重抓 K 棒。
 */
final class Updates {
    static final String ACTION_REFRESH = "tw.tradegate.REFRESH";
    static final String ACTION_SCHEDULED = "tw.tradegate.SCHEDULED";
    static final String ACTION_REDRAW = "tw.tradegate.REDRAW";
    private static final String EXTRA_BUSY = "busy";
    private static final int PERIODIC_ID = 1, MANUAL_ID = 2, SCHEDULED_ID = 3;
    private static final long PERIOD_MS = 60 * 60_000L;
    /** 廣播接收器最多只能跑 10 秒左右。 */
    private static final long DIRECT_MS = 8_000;
    /** 一次更新最多多久；背景工作最長 10 分鐘。 */
    private static final long RUN_MS = 3 * 60_000L;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    /** 畫面開著時要跟著重畫的人；在主執行緒呼叫。 */
    static final Set<Runnable> LISTENERS = new CopyOnWriteArraySet<>();

    /** 重畫過幾次。被別頁蓋住的頁收不到通知，回來時比對這個就知道要不要重組。 */
    static final java.util.concurrent.atomic.AtomicInteger VERSION = new java.util.concurrent.atomic.AtomicInteger();

    private Updates() {}

    static void redraw(Context context) {
        Context c = context.getApplicationContext();
        Widgets.drawAll(c);
        VERSION.incrementAndGet();
        for (Runnable r : LISTENERS) MAIN.post(r);
    }

    /** 真的去讀。在背景執行緒呼叫；回傳時一定不再顯示這一筆「更新中」。 */
    static void run(Context c, long busyId, CoinStore.Run run, long limitMs) {
        App app = App.get(c);
        try {
            new Refresher(app.store, app.calendar, app.http, app.clock)
                    .refresh(app.watchlist().symbols(), app.clock.now() + limitMs, run);
        } catch (RuntimeException e) {
            // 例如空間滿了寫不進去：保留舊資料，畫面會說資料已舊
            android.util.Log.w("trade-gate", "update failed", e);
        } finally {
            done(app, busyId);
            redraw(c);
        }
    }

    /** 立刻更新：按 ↻、加入幣種、剛放上小工具。receiver 是正在處理的廣播，沒有就傳 null。 */
    static void now(Context context, BroadcastReceiver receiver) {
        start(context, receiver == null ? null : receiver.goAsync(), false);
    }

    /** 同上；廣播已經 goAsync() 過，做完由這裡 finish()。 */
    static void nowWith(Context context, BroadcastReceiver.PendingResult pending) {
        start(context, pending, false);
    }

    /** 空間滿了連「更新中」都記不下來：不顯示它就好，不能讓按 ↻ 變成閃退。 */
    private static long begin(Context c) {
        try {
            return App.get(c).busyBegin();
        } catch (RuntimeException e) {
            android.util.Log.w("trade-gate", "cannot mark busy", e);
            return 0;
        }
    }

    private static void done(App app, long busyId) {
        try {
            app.busy.done(busyId);
        } catch (RuntimeException e) {
            android.util.Log.w("trade-gate", "cannot clear busy", e); // 過期後會自己變成更新失敗
        }
    }

    /** 固定時間到了。沒網路時等有網路再跑。 */
    static void scheduled(Context context, BroadcastReceiver receiver) {
        start(context, receiver == null ? null : receiver.goAsync(), true);
    }

    private static void start(Context context, BroadcastReceiver.PendingResult pending, boolean waitForNetwork) {
        Context c = context.getApplicationContext();
        long busyId = begin(c);
        boolean direct = restricted(c) || !enqueue(c, busyId, waitForNetwork);
        new Thread(() -> {
            try {
                redraw(c);
                scheduleTimeout(c);
                if (direct) runDirect(c, busyId, pending == null ? Busy.LIMIT_MS - 5_000 : DIRECT_MS);
            } finally {
                if (pending != null) pending.finish();
            }
        }).start();
    }

    /** 背景受限制：工作不會執行，廣播一結束行程就可能被凍結，所以趁現在直接讀，時間到就放棄。 */
    private static void runDirect(Context c, long busyId, long ms) {
        CoinStore.Run run = new CoinStore.Run();
        Thread t = new Thread(() -> run(c, busyId, run, ms));
        t.start();
        try {
            t.join(ms);
        } catch (InterruptedException ignored) {
        }
        if (t.isAlive()) {
            run.cancel();
            done(App.get(c), busyId);
            redraw(c);
        }
    }

    private static boolean restricted(Context c) {
        return Build.VERSION.SDK_INT >= 28 && c.getSystemService(ActivityManager.class).isBackgroundRestricted();
    }

    private static boolean enqueue(Context c, long busyId, boolean waitForNetwork) {
        PersistableBundle x = new PersistableBundle();
        x.putLong(EXTRA_BUSY, busyId);
        int id = waitForNetwork ? SCHEDULED_ID : MANUAL_ID;
        ComponentName job = new ComponentName(c, UpdateJob.class);
        // 先試「加急」；額度用完改排一般工作
        for (boolean expedited : new boolean[] {true, false}) {
            if (expedited && Build.VERSION.SDK_INT < 31) continue;
            JobInfo.Builder b = new JobInfo.Builder(id, job).setExtras(x);
            if (waitForNetwork) b.setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY);
            if (Build.VERSION.SDK_INT >= 31 && expedited) b.setExpedited(true);
            else if (!waitForNetwork) b.setOverrideDeadline(0);
            try {
                if (c.getSystemService(JobScheduler.class).schedule(b.build()) == JobScheduler.RESULT_SUCCESS) return true;
            } catch (RuntimeException e) {
                android.util.Log.w("trade-gate", "schedule failed", e);
            }
        }
        return false;
    }

    static long busyId(Context c, PersistableBundle extras) {
        return extras.containsKey(EXTRA_BUSY) ? extras.getLong(EXTRA_BUSY) : begin(c);
    }

    static long runMs() {
        return RUN_MS;
    }

    // ---- 排程 ----

    static void ensureScheduled(Context c) {
        JobScheduler js = c.getSystemService(JobScheduler.class);
        if (js.getPendingJob(PERIODIC_ID) == null) {
            js.schedule(new JobInfo.Builder(PERIODIC_ID, new ComponentName(c, UpdateJob.class))
                    .setPeriodic(PERIOD_MS).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true).build());
        }
        alarm(c, AlarmManager.RTC_WAKEUP, Schedule.next(System.currentTimeMillis()), pending(c, ACTION_SCHEDULED), 5 * 60_000L);
    }

    static void cancel(Context c) {
        c.getSystemService(JobScheduler.class).cancel(PERIODIC_ID);
        c.getSystemService(AlarmManager.class).cancel(pending(c, ACTION_SCHEDULED));
    }

    /** 「更新中」到期時主動重畫；行程被關掉也會響。 */
    private static void scheduleTimeout(Context c) {
        alarm(c, AlarmManager.ELAPSED_REALTIME_WAKEUP,
                android.os.SystemClock.elapsedRealtime() + Busy.LIMIT_MS + 500, pending(c, ACTION_REDRAW), 5_000);
    }

    private static PendingIntent pending(Context c, String action) {
        return PendingIntent.getBroadcast(c, 0, new Intent(c, EventReceiver.class).setAction(action),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private static void alarm(Context c, int type, long at, PendingIntent pi, long window) {
        AlarmManager am = c.getSystemService(AlarmManager.class);
        try {
            if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) {
                am.setExactAndAllowWhileIdle(type, at, pi);
                return;
            }
        } catch (SecurityException ignored) {
        }
        am.setWindow(type, at, window, pi);
    }
}
