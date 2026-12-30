package tw.tradegate;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** 按 ↻、固定時間、「更新中」逾時、改時間或時區、開機、App 更新。 */
public class EventReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        Context c = context.getApplicationContext();
        String action = String.valueOf(intent.getAction());
        if (Widgets.any(c)) Updates.ensureScheduled(c);
        switch (action) {
            case Updates.ACTION_REFRESH:
            case Intent.ACTION_TIME_CHANGED: // 手機時間被改，和幣安的差距要重新量
                Updates.now(c, this);
                break;
            case Updates.ACTION_SCHEDULED:
                Updates.scheduled(c, this);
                break;
            default:
                PendingResult pending = goAsync();
                new Thread(() -> {
                    try {
                        Updates.redraw(c);
                    } finally {
                        pending.finish();
                    }
                }).start();
        }
    }
}
