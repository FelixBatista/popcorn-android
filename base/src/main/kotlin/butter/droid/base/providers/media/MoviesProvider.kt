// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.providers.media

import android.content.Context
import butter.droid.base.BuildConfig
import butter.droid.base.ButterApplication
import butter.droid.base.R
import butter.droid.base.content.preferences.Prefs
import butter.droid.base.manager.updater.DhtManager
import butter.droid.base.providers.media.models.Genre
import butter.droid.base.providers.media.models.Media
import butter.droid.base.providers.media.models.Movie
import butter.droid.base.providers.media.response.MovieResponse
import butter.droid.base.providers.media.response.models.movies.Movie as MovieDto
import butter.droid.base.providers.subs.SubsProvider
import butter.droid.base.utils.LocaleUtils
import butter.droid.base.utils.PrefUtils
import com.fasterxml.jackson.databind.ObjectMapper
import okhttp3.Call
import okhttp3.OkHttpClient
import java.io.IOException

class MoviesProvider(
    context: Context, client: OkHttpClient, mapper: ObjectMapper,
    dhtManager: DhtManager?, subsProvider: SubsProvider?
) : MediaProvider(context, client, mapper, dhtManager, subsProvider, BuildConfig.MOVIE_URLS, "movies/", "movie/", 0) {
    private val catalog = CinemetaProvider(context, client, mapper)
    private val streams = TorrentioProvider(context, client, mapper)

    override fun getList(existingList: ArrayList<Media>?, filters: Filters?, callback: Callback) {
        catalog.getCatalog(true, filters, object : CinemetaProvider.Callback {
            override fun onSuccess(items: ArrayList<Media>) {
                callback.onSuccess(filters, ArrayList(existingList.orEmpty()).apply { addAll(items) })
            }
            override fun onFailure(e: Exception) = callback.onFailure(e)
        })
    }

    override fun getDetail(currentList: ArrayList<Media>?, index: Int?, callback: Callback) {
        val item = index?.let { currentList?.getOrNull(it) }
        if (item == null) return super.getDetail(currentList, index, callback)
        loadDetailMetadata(item, callback)
    }

    /** Loads title metadata through an independently cancelable request. */
    fun loadDetailMetadata(media: Media, callback: Callback): Call? =
        catalog.getMovie(media.videoId, object : CinemetaProvider.Callback {
            override fun onSuccess(items: ArrayList<Media>) = callback.onSuccess(null, items)
            override fun onFailure(e: Exception) = callback.onFailure(e)
        })

    override fun cancel() {
        super.cancel()
        catalog.cancel()
        streams.cancel()
    }

    interface MovieStreamsCallback {
        fun onSuccess(streams: Map<String, Media.Torrent>)
        fun onFailure(e: Exception)
    }

    /**
     * Resolves streams on demand and retains successful results on the movie.
     * The returned call can be canceled independently. Cached results and invalid
     * requests invoke the callback synchronously and return null.
     */
    fun getMovieStreams(movie: Movie, callback: MovieStreamsCallback): Call? {
        val locale = LocaleUtils.toLocale(PrefUtils.get(context, Prefs.CONTENT_LOCALE, ButterApplication.getSystemLanguage())).language
        val cached = movie.torrents?.get(locale)
        if (!cached.isNullOrEmpty()) {
            callback.onSuccess(cached)
            return null
        }
        return streams.getMovieStreams(movie.imdbId, object : TorrentioProvider.Callback {
            override fun onSuccess(streams: List<TorrentioProvider.Stream>) {
                val torrents = streams.toTorrents()
                if (torrents.isEmpty()) {
                    callback.onFailure(IOException("Torrentio returned no movie streams"))
                    return
                }
                movie.torrents = (movie.torrents ?: HashMap()).apply { put(locale, torrents) }
                callback.onSuccess(torrents)
            }
            override fun onFailure(e: Exception) = callback.onFailure(e)
        })
    }

    @Throws(IOException::class)
    override fun getResponseFormattedList(responseStr: String, currentList: ArrayList<Media>): ArrayList<Media> {
        val list: List<MovieDto> = mapper.readValue(responseStr, mapper.typeFactory.constructCollectionType(List::class.java, MovieDto::class.java))
        return if (list.isEmpty()) currentList else MovieResponse(list).formatListForPopcorn(context, currentList, this, getSubsProvider())
    }

    @Throws(IOException::class)
    override fun getResponseDetailsFormattedList(responseStr: String): ArrayList<Media> {
        val detail = mapper.readValue(responseStr, MovieDto::class.java)
        return MovieResponse(arrayListOf(detail)).formatListForPopcorn(context, arrayListOf(), this, getSubsProvider())
    }

    override fun getLoadingMessage() = R.string.loading_movies
    override fun getGenres(): List<Genre> = CinemetaProvider.genres(true)
    override fun getNavigation(): List<NavInfo> = listOf(
        NavInfo(R.id.movie_filter_trending, Filters.Sort.TRENDING, Filters.Order.DESC, context.getString(R.string.trending), R.drawable.movie_filter_trending),
        NavInfo(R.id.movie_filter_popular_now, Filters.Sort.POPULARITY, Filters.Order.DESC, context.getString(R.string.popular), R.drawable.movie_filter_popular_now),
        NavInfo(R.id.movie_filter_top_rated, Filters.Sort.RATING, Filters.Order.DESC, context.getString(R.string.top_rated), R.drawable.movie_filter_top_rated),
        NavInfo(R.id.movie_filter_release_date, Filters.Sort.DATE, Filters.Order.DESC, context.getString(R.string.release_date), R.drawable.movie_filter_release_date),
        NavInfo(R.id.movie_filter_year, Filters.Sort.YEAR, Filters.Order.DESC, context.getString(R.string.year), R.drawable.movie_filter_year),
        NavInfo(R.id.movie_filter_a_to_z, Filters.Sort.ALPHABET, Filters.Order.ASC, context.getString(R.string.a_to_z), R.drawable.movie_filter_a_to_z)
    )
}

internal fun List<TorrentioProvider.Stream>.toTorrents(): MutableMap<String, Media.Torrent> =
    associateTo(LinkedHashMap()) { it.quality to it.torrent }
