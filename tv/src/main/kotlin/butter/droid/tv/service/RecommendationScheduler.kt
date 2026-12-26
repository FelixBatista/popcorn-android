// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.tv.service

import android.content.Context
import androidx.core.app.NotificationManagerCompat
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import butter.droid.tv.service.recommendation.RecommendationBuilder
import java.util.concurrent.TimeUnit

/** Periodic TV recommendations are enabled explicitly in settings. */
object RecommendationScheduler {
    private const val WORK = "tv-recommendations"
    private fun preferences(context: Context) = context.getSharedPreferences(WORK, Context.MODE_PRIVATE)

    @JvmStatic fun isEnabled(context: Context) = preferences(context).getBoolean("enabled", false)
    @JvmStatic fun setEnabled(context: Context, enabled: Boolean) {
        preferences(context).edit().putBoolean("enabled", enabled).apply()
        if (enabled) scheduleIfEnabled(context)
        else {
            WorkManager.getInstance(context).cancelUniqueWork(WORK)
            val notifications = NotificationManagerCompat.from(context)
            for (id in -20..0) notifications.cancel(id)
        }
    }

    @JvmStatic fun scheduleIfEnabled(context: Context) {
        if (!isEnabled(context)) return
        RecommendationBuilder.ensureChannel(context)
        val constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
        val request = PeriodicWorkRequestBuilder<RecommendationWorker>(12, TimeUnit.HOURS)
            .setConstraints(constraints).build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, request)
    }
}
