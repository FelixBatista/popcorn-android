// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.providers.media

import android.content.Context
import butter.droid.base.BuildConfig
import butter.droid.base.R
import butter.droid.base.manager.updater.DhtManager
import butter.droid.base.providers.media.models.Episode
import butter.droid.base.providers.media.models.Genre
import butter.droid.base.providers.media.models.Media
import butter.droid.base.providers.media.models.Show
import butter.droid.base.providers.media.response.TVDetailsReponse
import butter.droid.base.providers.media.response.TVResponse
import butter.droid.base.providers.media.response.models.shows.Show as ShowDto
import butter.droid.base.providers.media.response.models.shows.ShowDetails
import butter.droid.base.providers.subs.SubsProvider
import com.fasterxml.jackson.databind.ObjectMapper
import okhttp3.Call
import okhttp3.OkHttpClient
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

class TVProvider(
    context: Context, client: OkHttpClient, mapper: ObjectMapper,
    dhtManager: DhtManager?, subsProvider: SubsProvider?
) : MediaProvider(context, client, mapper, dhtManager, subsProvider, BuildConfig.TV_URLS, "shows/", "show/", 0) {
    private val catalog = CinemetaProvider(context, client, mapper)
    private val streams = TorrentioProvider(context, client, mapper)
    private val generation = AtomicInteger()

    override fun getList(existingList: ArrayList<Media>?, filters: Filters?, callback: Callback) {
        catalog.getCatalog(false, filters, object : CinemetaProvider.Callback {
            override fun onSuccess(items: ArrayList<Media>) {
                callback.onSuccess(filters, ArrayList(existingList.orEmpty()).apply { addAll(items) })
            }
            override fun onFailure(e: Exception) = callback.onFailure(e)
        })
    }

    override fun getDetail(currentList: ArrayList<Media>?, index: Int?, callback: Callback) {
        loadDetail(currentList, index, callback, true)
    }

    /** Loads metadata without resolving every episode. */
    fun getDetailMetadata(currentList: ArrayList<Media>?, index: Int?, callback: Callback) {
        loadDetail(currentList, index, callback, false)
    }

    /** Loads metadata through an independently cancelable request. */
    fun loadDetailMetadata(media: Media, callback: Callback): Call? =
        loadDetail(arrayListOf(media), 0, callback, false)

    private fun loadDetail(currentList: ArrayList<Media>?, index: Int?, callback: Callback, enrichAll: Boolean): Call? {
        val item = index?.let { currentList?.getOrNull(it) }
        if (item == null) {
            callback.onFailure(IOException("Invalid show detail selection"))
            return null
        }
        return catalog.getShow(item.videoId, object : CinemetaProvider.Callback {
            override fun onSuccess(items: ArrayList<Media>) {
                if (enrichAll) enrichDetails(items, callback) else callback.onSuccess(null, items)
            }
            override fun onFailure(e: Exception) = callback.onFailure(e)
        })
    }

    interface EpisodeStreamsCallback {
        fun onSuccess(streams: Map<String, Media.Torrent>)
        fun onFailure(e: Exception)
    }

    /** Returns an independently cancelable call, or null after synchronous validation failure. */
    fun getEpisodeStreams(show: Show?, episode: Episode?, callback: EpisodeStreamsCallback): Call? {
        if (show?.imdbId.isNullOrEmpty() || episode == null || episode.season <= 0 || episode.episode <= 0) {
            callback.onFailure(IOException("Missing episode stream identity"))
            return null
        }
        return streams.getEpisodeStreams(show?.imdbId, episode.season, episode.episode, object : TorrentioProvider.Callback {
            override fun onSuccess(streams: List<TorrentioProvider.Stream>) {
                val torrents = streams.toTorrents()
                if (torrents.isEmpty()) {
                    callback.onFailure(IOException("Torrentio returned no episode streams"))
                    return
                }
                episode.torrents = torrents
                callback.onSuccess(torrents)
            }
            override fun onFailure(e: Exception) = callback.onFailure(e)
        })
    }

    override fun cancel() {
        generation.incrementAndGet()
        super.cancel()
        catalog.cancel()
        streams.cancel()
    }

    override fun enrichDetails(formattedData: ArrayList<Media>, callback: Callback) {
        val show = formattedData.firstOrNull() as? Show ?: return super.enrichDetails(formattedData, callback)
        val episodes = show.episodes.filter { it.season > 0 && it.episode > 0 }
        if (show.imdbId.isNullOrEmpty() || episodes.isEmpty()) return super.enrichDetails(formattedData, callback)
        val token = generation.get()
        // Serialize scheduling so immediate failures cannot recurse through a large season.
        class Enrichment {
            var next = 0
            var remaining = episodes.size
            var done = false

            fun launch() {
                if (done) return
                if (generation.get() != token) {
                    done = true
                    callback.onFailure(IOException("Canceled"))
                    return
                }
                if (next >= episodes.size) return
                val episode = episodes[next++]
                streams.getEpisodeStreams(show.imdbId, episode.season, episode.episode, object : TorrentioProvider.Callback {
                    override fun onSuccess(streams: List<TorrentioProvider.Stream>) = finish(streams.toTorrents())
                    override fun onFailure(e: Exception) = finish(null)
                    private fun finish(torrents: MutableMap<String, Media.Torrent>?) {
                        SCHEDULER.execute {
                            if (done) return@execute
                            if (!torrents.isNullOrEmpty()) episode.torrents = torrents
                            remaining--
                            if (generation.get() != token) {
                                done = true
                                callback.onFailure(IOException("Canceled"))
                            } else if (remaining == 0) {
                                done = true
                                callback.onSuccess(null, formattedData)
                            } else launch()
                        }
                    }
                })
            }
        }
        SCHEDULER.execute {
            val enrichment = Enrichment()
            repeat(minOf(4, episodes.size)) { enrichment.launch() }
        }
    }

    @Throws(IOException::class)
    override fun getResponseFormattedList(responseStr: String, currentList: ArrayList<Media>): ArrayList<Media> {
        val list: List<ShowDto> = mapper.readValue(responseStr, mapper.typeFactory.constructCollectionType(List::class.java, ShowDto::class.java))
        return if (list.isEmpty()) currentList else TVResponse(list).formatListForPopcorn(context, currentList, this, getSubsProvider())
    }

    @Throws(IOException::class)
    override fun getResponseDetailsFormattedList(responseStr: String): ArrayList<Media> {
        val detail = mapper.readValue(responseStr, ShowDetails::class.java)
        return TVDetailsReponse().formatDetailForPopcorn(context, detail, this, getSubsProvider())
    }

    override fun getGenres(): List<Genre> = CinemetaProvider.genres(false)
    override fun getNavigation(): List<NavInfo> = listOf(
        NavInfo(R.id.tvshow_filter_trending, Filters.Sort.TRENDING, Filters.Order.DESC, context.getString(R.string.trending), R.drawable.tvshow_filter_trending),
        NavInfo(R.id.tvshow_filter_popular_now, Filters.Sort.POPULARITY, Filters.Order.DESC, context.getString(R.string.popular), R.drawable.tvshow_filter_popular_now),
        NavInfo(R.id.tvshow_filter_top_rated, Filters.Sort.RATING, Filters.Order.DESC, context.getString(R.string.top_rated), R.drawable.tvshow_filter_top_rated),
        NavInfo(R.id.tvshow_filter_last_updated, Filters.Sort.DATE, Filters.Order.DESC, context.getString(R.string.last_updated), R.drawable.tvshow_filter_last_updated),
        NavInfo(R.id.tvshow_filter_year, Filters.Sort.YEAR, Filters.Order.DESC, context.getString(R.string.year), R.drawable.tvshow_filter_year),
        NavInfo(R.id.tvshow_filter_a_to_z, Filters.Sort.ALPHABET, Filters.Order.DESC, context.getString(R.string.a_to_z), R.drawable.tvshow_filter_a_to_z)
    )

    private companion object {
        val SCHEDULER = Executors.newSingleThreadExecutor { task ->
            Thread(task, "show-stream-enrichment").apply { isDaemon = true }
        }
    }
}
