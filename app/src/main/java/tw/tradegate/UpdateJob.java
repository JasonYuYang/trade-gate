package tw.tradegate;

import android.app.job.JobParameters;
import android.app.job.JobService;
import android.content.Context;

import tw.tradegate.core.data.CoinStore;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public class UpdateJob extends JobService {
    private final Map<Integer, CoinStore.Run> runs = new ConcurrentHashMap<>();

    @Override
    public boolean onStartJob(JobParameters params) {
        Context c = getApplicationContext();
        CoinStore.Run run = new CoinStore.Run();
        runs.put(params.getJobId(), run);
        new Thread(() -> {
            long busyId = Updates.busyId(c, params.getExtras());
            Updates.redraw(c);
            Updates.run(c, busyId, run, Updates.runMs());
            if (runs.remove(params.getJobId(), run) && !run.cancelled()) jobFinished(params, false);
        }).start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        CoinStore.Run run = runs.remove(params.getJobId());
        if (run != null) run.cancel(); // 之後不會再寫入
        return true; // 請系統找時間重跑
    }
}
