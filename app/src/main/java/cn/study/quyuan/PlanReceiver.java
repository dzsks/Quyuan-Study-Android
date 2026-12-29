package cn.study.quyuan;

import android.app.AlarmManager;
import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PersistableBundle;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** The alarm delivers only a random local task key. Network I/O belongs to the job. */
public final class PlanReceiver extends BroadcastReceiver {
    static final String FIRE = "cn.study.quyuan.FIRE";

    @Override public void onReceive(Context context, Intent intent) {
        Context c = context.getApplicationContext();
        String action = intent.getAction();
        if (FIRE.equals(action) && intent.getData() != null) {
            Plans.fire(c, intent.getData().getLastPathSegment());
        } else if (Intent.ACTION_BOOT_COMPLETED.equals(action)) {
            Plans.restore(c, true);
        } else if (Intent.ACTION_MY_PACKAGE_REPLACED.equals(action) ||
                AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED.equals(action)) {
            Plans.restore(c);
        }
    }

    static boolean enqueue(Context c, int id, String key) {
        JobScheduler scheduler = c.getSystemService(JobScheduler.class);
        PersistableBundle extras = new PersistableBundle();
        extras.putString("key", key);
        JobInfo.Builder b = new JobInfo.Builder(id, new ComponentName(c, Runner.class))
                .setExtras(extras).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY);
        if (Build.VERSION.SDK_INT >= 31) {
            if (scheduler.schedule(b.setExpedited(true).build()) == JobScheduler.RESULT_SUCCESS) return true;
            b.setExpedited(false);
        }
        return scheduler.schedule(b.build()) == JobScheduler.RESULT_SUCCESS;
    }

    public static final class Runner extends JobService {
        private static final ExecutorService SERIAL = Executors.newSingleThreadExecutor();
        private final Handler main = new Handler(Looper.getMainLooper());
        private final Set<String> running = new HashSet<>();

        @Override public boolean onStartJob(JobParameters params) {
            String key = params.getExtras().getString("key");
            if (key == null || !running.add(key)) return false;
            SERIAL.execute(() -> {
                try {
                    Plans.run(getApplicationContext(), key);
                } finally {
                    main.post(() -> {
                        if (running.remove(key)) jobFinished(params, false);
                    });
                }
            });
            return true;
        }

        @Override public boolean onStopJob(JobParameters params) {
            String key = params.getExtras().getString("key");
            if (running.remove(key)) Plans.stopped(getApplicationContext(), key);
            return false;
        }
    }
}
