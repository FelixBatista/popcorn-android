// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.providers.media

import android.content.Context
import android.os.Handler
import android.os.Looper
import butter.droid.base.manager.provider.ProviderManager
import butter.droid.base.providers.media.models.Media
import butter.droid.base.providers.media.models.Episode
import butter.droid.base.utils.LibraryStore
import org.popcorntime.shared.CatalogDiscovery
import org.popcorntime.shared.DiscoveryFilter
import org.popcorntime.shared.DiscoveryRecord
import org.popcorntime.shared.SearchQuery
import java.util.concurrent.Executors

/** Bounded catalog index for suggestions, offline discovery and metadata-aware search. */
object AndroidCatalogDiscovery {
    private data class Indexed(val media: Media, val record: DiscoveryRecord)
    private val cache = LinkedHashMap<String, Indexed>()
    private const val MAX_RECORDS = 1000
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()

    fun key(media: Media): String = "${media.getProviderType()}:${media.videoId.orEmpty()}"

    @Synchronized fun remember(media: Media, genres: List<String>, cast: List<String>, directors: List<String>) {
        if (media.videoId.isNullOrBlank()) return
        val id = key(media)
        val old = cache[id]?.record
        if (media.ageRating.isNullOrBlank()) media.ageRating = old?.certification?.takeIf(String::isNotBlank)
        val record = DiscoveryRecord(id, media.title.orEmpty(), genres.ifEmpty { old?.genres.orEmpty() },
            cast.ifEmpty { old?.cast.orEmpty() }, directors.ifEmpty { old?.directors.orEmpty() },
            media.year.orEmpty().ifEmpty { old?.year.orEmpty() }, media.ageRating.orEmpty().ifEmpty { old?.certification.orEmpty() })
        cache.remove(id)
        cache[id] = Indexed(media, record)
        while (cache.size > MAX_RECORDS) cache.remove(cache.keys.first())
    }

    @Synchronized private fun snapshot() = cache.toMap()

    fun search(context: Context, query: String, filter: DiscoveryFilter = DiscoveryFilter(), profile: String = LibraryStore.activeProfileId(context)): List<Media> {
        val records = snapshot()
        val selected = LibraryStore.profile(context, profile) ?: return emptyList()
        return CatalogDiscovery.search(records.values.map { it.record }, query, filter)
            .mapNotNull { records[it.id]?.media }.filter { LibraryStore.allows(context, it, selected) }
    }

    fun recommendations(context: Context, profile: String = LibraryStore.activeProfileId(context)): List<Media> {
        val records = snapshot()
        val selected = LibraryStore.profile(context, profile) ?: return emptyList()
        val watched = LibraryStore.entries(context, profile).mapNotNull { it.info?.getMedia() }
            .map { media ->
                if (media is Episode && !media.imdbId.isNullOrBlank()) "${media.getProviderType()}:${media.imdbId}"
                else key(media)
            }.toSet()
        return CatalogDiscovery.recommend(records.values.map { it.record }, watched)
            .mapNotNull { records[it.id]?.media }.filter { LibraryStore.allows(context, it, selected) }
    }

    fun similar(context: Context, media: Media, profile: String = LibraryStore.activeProfileId(context)): List<Media> {
        val records = snapshot()
        val selected = LibraryStore.profile(context, profile) ?: return emptyList()
        return CatalogDiscovery.recommend(records.values.map { it.record }, setOf(key(media)))
            .mapNotNull { records[it.id]?.media }.filter { LibraryStore.allows(context, it, selected) }
    }

    /**
     * Fetch both catalogs. Optional partial results and the final callback are delivered
     * on the main thread. The caller still owns request generation and view lifetime.
     */
    fun query(
        context: Context, providers: ProviderManager, query: String, filter: DiscoveryFilter,
        profile: String, onPartial: ((List<Media>) -> Unit)? = null, callback: (List<Media>, Boolean) -> Unit,
    ) {
        val app = context.applicationContext
        val normalizedQuery = SearchQuery.normalize(query)
        val available = listOf(ProviderManager.PROVIDER_TYPE_MOVIE, ProviderManager.PROVIDER_TYPE_SHOW)
            .mapNotNull(providers::getMediaProvider)

        // Snapshot and filter off the main thread. The serial worker preserves the order
        // of partial and final deliveries even when providers respond concurrently.
        fun deliver(partial: Boolean, failed: Boolean) {
            worker.execute {
                val results = try {
                    if (normalizedQuery.isBlank() && filter == DiscoveryFilter()) recommendations(app, profile)
                    else search(app, normalizedQuery, filter, profile)
                } catch (_: Exception) {
                    null
                }
                main.post {
                    if (LibraryStore.activeProfileId(app) != profile) {
                        if (!partial) callback(emptyList(), true)
                    } else if (partial) {
                        if (results != null) onPartial?.invoke(results)
                    } else {
                        callback(results.orEmpty(), failed || results == null)
                    }
                }
            }
        }

        if (available.isEmpty()) {
            deliver(partial = false, failed = true)
            return
        }
        val progress = CatalogQueryProgress(available.size)
        available.forEachIndexed { index, provider ->
            fun finish(success: Boolean) {
                main.post {
                    val update = progress.complete(index, success) ?: return@post
                    if (update.finished) deliver(partial = false, failed = !update.succeeded)
                    else if (success && onPartial != null) deliver(partial = true, failed = false)
                }
            }
            val filters = MediaProvider.Filters().apply {
                keywords = normalizedQuery.takeIf(String::isNotEmpty)
                genre = filter.genre
                page = 1
            }
            try {
                provider.getList(filters, object : MediaProvider.Callback {
                    override fun onSuccess(filters: MediaProvider.Filters?, items: ArrayList<Media>?) = finish(true)
                    override fun onFailure(e: Exception?) = finish(false)
                })
            } catch (_: Exception) {
                finish(false)
            }
        }
    }
}

/** Tracks each provider once. Accessed only from the main thread. */
internal class CatalogQueryProgress(private val count: Int) {
    data class Update(val finished: Boolean, val succeeded: Boolean)
    private val completed = BooleanArray(count)
    private var remaining = count
    private var succeeded = false

    fun complete(index: Int, success: Boolean): Update? {
        if (completed[index]) return null
        completed[index] = true
        remaining--
        succeeded = succeeded || success
        return Update(remaining == 0, succeeded)
    }
}
