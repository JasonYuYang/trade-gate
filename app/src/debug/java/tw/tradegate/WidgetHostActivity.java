package tw.tradegate;

import android.app.Activity;
import android.appwidget.AppWidgetHost;
import android.appwidget.AppWidgetHostView;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProviderInfo;
import android.content.ComponentName;
import android.os.Bundle;
import android.widget.LinearLayout;

/**
 * 模擬器截圖用的小桌面：上面放中尺寸、下面放大尺寸，走和主畫面一樣的系統路徑。
 * 先執行 `adb shell appwidget grantbind --package tw.tradegate`。
 */
public class WidgetHostActivity extends Activity {
    private AppWidgetHost host;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        host = new AppWidgetHost(this, 1);
        LinearLayout root = Ui.column(this);
        root.setBackgroundColor(0xFF607D8B);
        root.setPadding(Ui.dp(this, 8), Ui.dp(this, 48), Ui.dp(this, 8), 0);
        add(root, MediumWidget.class, 160);
        add(root, LargeWidget.class, 380);
        setContentView(root);
    }

    private void add(LinearLayout root, Class<?> provider, int heightDp) {
        AppWidgetManager m = AppWidgetManager.getInstance(this);
        int id = host.allocateAppWidgetId();
        int widthDp = Math.round(getResources().getDisplayMetrics().widthPixels / getResources().getDisplayMetrics().density) - 16;
        Bundle size = new Bundle();
        size.putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, widthDp);
        size.putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, widthDp);
        size.putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, heightDp);
        size.putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, heightDp);
        if (!m.bindAppWidgetIdIfAllowed(id, new ComponentName(this, provider), size)) {
            throw new IllegalStateException("先執行 adb shell appwidget grantbind --package " + getPackageName());
        }
        AppWidgetProviderInfo info = m.getAppWidgetInfo(id);
        AppWidgetHostView v = host.createView(getApplicationContext(), id, info);
        v.setPadding(0, 0, 0, 0);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(Ui.dp(this, widthDp), Ui.dp(this, heightDp));
        p.bottomMargin = Ui.dp(this, 12);
        root.addView(v, p);
    }

    @Override
    protected void onStart() {
        super.onStart();
        host.startListening();
    }

    @Override
    protected void onStop() {
        host.stopListening();
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        if (isFinishing()) host.deleteHost();
        super.onDestroy();
    }
}
