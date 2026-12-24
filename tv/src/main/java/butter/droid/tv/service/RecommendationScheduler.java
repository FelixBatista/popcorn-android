package butter.droid.tv.service;

import android.content.Context;
import android.content.SharedPreferences;
import androidx.core.app.NotificationManagerCompat;
import androidx.work.Constraints;
import androidx.work.ExistingPeriodicWorkPolicy;
import androidx.work.NetworkType;
import androidx.work.PeriodicWorkRequest;
import androidx.work.WorkManager;
import java.util.concurrent.TimeUnit;
import butter.droid.tv.service.recommendation.RecommendationBuilder;

/** Periodic TV recommendations are enabled explicitly in settings. */
public final class RecommendationScheduler {
    private static final String WORK = "tv-recommendations";
    private RecommendationScheduler() {}

    private static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences(WORK, Context.MODE_PRIVATE);
    }

    public static boolean isEnabled(Context context) {
        return preferences(context).getBoolean("enabled", false);
    }

    public static void setEnabled(Context context, boolean enabled) {
        preferences(context).edit().putBoolean("enabled", enabled).apply();
        if (enabled) {
            scheduleIfEnabled(context);
        } else {
            WorkManager.getInstance(context).cancelUniqueWork(WORK);
            NotificationManagerCompat notifications = NotificationManagerCompat.from(context);
            for (int id = -20; id <= 0; id++) notifications.cancel(id);
        }
    }

    public static void scheduleIfEnabled(Context context) {
        if (!isEnabled(context)) return;
        RecommendationBuilder.ensureChannel(context);
        Constraints constraints = new Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build();
        PeriodicWorkRequest request = new PeriodicWorkRequest.Builder(RecommendationWorker.class, 12, TimeUnit.HOURS)
                .setConstraints(constraints).build();
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, request);
    }
}
