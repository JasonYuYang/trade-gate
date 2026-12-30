package tw.tradegate;

import android.content.Context;
import android.content.Intent;
import android.util.Log;
import android.widget.RemoteViews;
import android.widget.RemoteViewsService;

import tw.tradegate.core.board.Board;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/** Android 11 以下的可捲動清單；12 以上直接把每一行放進小工具，用不到這裡。 */
public class ListService extends RemoteViewsService {
    @Override
    public RemoteViewsFactory onGetViewFactory(Intent intent) {
        float w;
        try {
            w = Float.parseFloat(intent.getData().getSchemeSpecificPart().replaceAll(".*/", ""));
        } catch (RuntimeException e) {
            w = 250;
        }
        Context c = getApplicationContext();
        return new Rows(c, w, () -> Widgets.source(c));
    }

    static final class Rows implements RemoteViewsFactory {
        private final Context c;
        private final float width;
        private final Supplier<Face.Source> source;
        private List<RemoteViews> views = List.of();

        Rows(Context c, float width, Supplier<Face.Source> source) {
            this.c = c;
            this.width = width;
            this.source = source;
        }

        /** 系統在背景執行緒呼叫，做完才會來拿每一行。這裡丟例外，桌面會一直停在「讀取中」。 */
        @Override
        public void onDataSetChanged() {
            List<RemoteViews> out = new ArrayList<>();
            try {
                Face.Source s = source.get();
                Face.Measure m = Widgets.measure(c);
                for (Board.Row r : Face.list(s)) out.add(Widgets.item(c, r, width, m));
                if (s.message() != null) out.add(Widgets.itemText(c, s.message()));
            } catch (RuntimeException e) {
                Log.w("trade-gate", "cannot build list", e);
                out.clear();
                out.add(Widgets.itemText(c, "清單畫不出來，點開 App 看"));
            }
            views = out;
        }

        @Override
        public RemoteViews getViewAt(int i) {
            List<RemoteViews> v = views;
            return i >= 0 && i < v.size() ? v.get(i) : getLoadingView();
        }

        @Override
        public int getCount() {
            return views.size();
        }

        @Override
        public RemoteViews getLoadingView() {
            return Widgets.itemText(c, "讀取中…");
        }

        @Override
        public int getViewTypeCount() {
            return 1;
        }

        @Override
        public long getItemId(int i) {
            return i;
        }

        @Override
        public boolean hasStableIds() {
            return false;
        }

        @Override
        public void onCreate() {
        }

        @Override
        public void onDestroy() {
        }
    }
}
