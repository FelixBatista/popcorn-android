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

    /** Fetch both catalog types. The caller owns request generation and ignores obsolete results. */
    fun query(
        context: Context, providers: ProviderManager, query: String, filter: DiscoveryFilter,
        profile: String, callback: (List<Media>, Boolean) -> Unit,
    ) {
        val app = context.applicationContext
        val available = listOf(ProviderManager.PROVIDER_TYPE_MOVIE, ProviderManager.PROVIDER_TYPE_SHOW)
            .mapNotNull(providers::getMediaProvider)
        if (available.isEmpty()) { main.post { callback(search(app, query, filter, profile), true) }; return }
        var remaining = available.size
        var succeeded = false
        available.forEach { provider ->
            val filters = MediaProvider.Filters().apply {
                keywords = query.trim().takeIf(String::isNotEmpty)
                genre = filter.genre
                page = 1
            }
            provider.getList(filters, object : MediaProvider.Callback {
                override fun onSuccess(filters: MediaProvider.Filters?, items: ArrayList<Media>?) = finish(true)
                override fun onFailure(e: Exception?) = finish(false)
                private fun finish(success: Boolean) {
                    main.post {
                        succeeded = succeeded || success
                        remaining--
                        if (remaining == 0) {
                            val failed = !succeeded
                            worker.execute {
                                val results = if (query.isBlank() && filter == DiscoveryFilter())
                                    recommendations(app, profile) else search(app, query, filter, profile)
                                main.post { callback(results, failed) }
                            }
                        }
                    }
                }
            })
        }
    }
}
