package tw.tradegate;

import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;
import android.os.Bundle;
import android.util.Log;

import tw.tradegate.core.board.Schedule;
import tw.tradegate.core.data.CoinStore;
import tw.tradegate.core.data.Refresher;

/** 中、大尺寸共用的生命週期。 */
abstract class BoardWidget extends AppWidgetProvider {
    /** 剛放上桌面、開機後，還有系統每 30 分鐘一次（鬧鐘和工作都沒跑時的補漏）。 */
    @Override
    public void onUpdate(Context context, AppWidgetManager manager, int[] ids) {
        Context c = context.getApplicationContext();
        PendingResult pending = goAsync();
        new Thread(() -> {
            boolean handedOver = false;
            try {
                Updates.ensureScheduled(c);
                if (old(c)) {
                    handedOver = true;
                    Updates.nowWith(c, pending);
                } else {
                    Widgets.drawAll(c);
                }
            } finally {
                if (!handedOver && pending != null) pending.finish();
            }
        }).start();
    }

    /** 上次成功之後又過了一個該更新的時間點，或上次沒成功。 */
    static boolean old(Context c) {
        try {
            CoinStore store = App.get(c).store;
            CoinStore.LastRun last = store.lastRun();
            return last.outcome != Refresher.Outcome.DONE || Schedule.next(last.doneAt) <= store.now();
        } catch (RuntimeException e) {
            Log.w("trade-gate", "cannot read last run", e);
            return false; // 讀不到儲存的資料：直接畫，畫面會說出錯
        }
    }

    @Override
    public void onAppWidgetOptionsChanged(Context context, AppWidgetManager manager, int id, Bundle options) {
        Context c = context.getApplicationContext();
        PendingResult pending = goAsync();
        new Thread(() -> {
            try {
                Widgets.drawAll(c);
            } finally {
                if (pending != null) pending.finish();
            }
        }).start();
    }

    @Override
    public void onDisabled(Context context) {
        Context c = context.getApplicationContext();
        if (!Widgets.any(c)) Updates.cancel(c);
    }
}
