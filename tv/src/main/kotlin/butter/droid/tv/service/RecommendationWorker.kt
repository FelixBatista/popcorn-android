// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.tv.service

import android.app.PendingIntent
import android.content.Context
import androidx.core.app.TaskStackBuilder
import androidx.work.Worker
import androidx.work.WorkerParameters
import butter.droid.base.providers.media.CinemetaProvider
import butter.droid.base.providers.media.MediaProvider
import butter.droid.base.providers.media.models.Media
import butter.droid.base.providers.media.models.Movie
import butter.droid.base.providers.media.models.Show
import butter.droid.base.utils.VersionUtils
import butter.droid.tv.R
import butter.droid.tv.TVButterApplication
import butter.droid.tv.activities.TVMediaDetailActivity
import butter.droid.tv.service.recommendation.RecommendationBuilder
import com.fasterxml.jackson.databind.ObjectMapper
import okhttp3.OkHttpClient
import timber.log.Timber
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject

class RecommendationWorker(context: Context, parameters: WorkerParameters) : Worker(context, parameters) {
    @Inject lateinit var client: OkHttpClient
    @Inject lateinit var mapper: ObjectMapper

    override fun doWork(): Result {
        if (!RecommendationScheduler.isEnabled(applicationContext) || !VersionUtils.isAndroidTV()) return Result.success()
        TVButterApplication.getAppContext().component.inject(this)
        val filters = MediaProvider.Filters().apply {
            order = MediaProvider.Filters.Order.DESC
            sort = MediaProvider.Filters.Sort.TRENDING
        }
        val catalog = CinemetaProvider(applicationContext, client, mapper)
        val finished = CountDownLatch(2)
        val movies = AtomicReference<List<Media>>(emptyList())
        val shows = AtomicReference<List<Media>>(emptyList())
        fetch(catalog, true, filters, movies, finished)
        fetch(catalog, false, filters, shows, finished)
        try {
            if (!finished.await(40, TimeUnit.SECONDS)) { catalog.cancel(); return Result.retry() }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            catalog.cancel()
            return Result.retry()
        }
        if (movies.get().isEmpty() && shows.get().isEmpty()) return Result.retry()
        if (!RecommendationScheduler.isEnabled(applicationContext)) return Result.success()
        val builder = RecommendationBuilder().setContext(applicationContext).setSmallIcon(R.drawable.header_logo)
        var id = 0
        (movies.get().filterIsInstance<Movie>().take(10) + shows.get().filterIsInstance<Show>().take(10)).forEach { media ->
            id--
            val description = when (media) {
                is Movie -> media.synopsis
                is Show -> media.episodes.lastOrNull()?.let { applicationContext.getString(R.string.episode_number_format, it.episode) }
                    ?: media.synopsis
                else -> null
            }
            builder.setId(id).setPriority(id).setTitle(media.title).setDescription(description)
                .setImage(media.image).setBackgroundContentUri(media.headerImage?.takeIf { it.startsWith("https://") })
                .setIntent(pendingIntent(media)).build()
        }
        return Result.success()
    }

    private fun fetch(catalog: CinemetaProvider, movies: Boolean, filters: MediaProvider.Filters,
                      result: AtomicReference<List<Media>>, finished: CountDownLatch) {
        catalog.getCatalog(movies, filters, object : CinemetaProvider.Callback {
            override fun onSuccess(items: ArrayList<Media>) { result.set(items.toList()); finished.countDown() }
            override fun onFailure(e: Exception) { Timber.w(e, "Could not fetch TV recommendations"); finished.countDown() }
        })
    }

    private fun pendingIntent(media: Media): PendingIntent? {
        val intent = TVMediaDetailActivity.buildIntent(applicationContext, media).apply { action = media.videoId }
        return TaskStackBuilder.create(applicationContext).addParentStack(TVMediaDetailActivity::class.java)
            .addNextIntent(intent).getPendingIntent(0, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }
}
