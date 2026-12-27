package butter.droid.base.providers.media

import android.content.Context
import butter.droid.base.R
import butter.droid.base.content.preferences.ServiceEndpoints
import butter.droid.base.providers.BaseProvider
import butter.droid.base.providers.media.models.Episode
import butter.droid.base.providers.media.models.Genre
import butter.droid.base.providers.media.models.Media
import butter.droid.base.providers.media.models.Movie
import butter.droid.base.providers.media.models.Show
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import okhttp3.Call
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.popcorntime.shared.CatalogPaths
import java.io.IOException
import java.net.URLEncoder

/** Loads movie and series metadata for the Android catalog. */
class CinemetaProvider(context: Context, client: OkHttpClient, mapper: ObjectMapper) : BaseProvider(client, mapper) {
    private val context = context.applicationContext

    fun getCatalog(movies: Boolean, filters: MediaProvider.Filters?, callback: Callback) {
        request(catalogPath(movies, filters), callback) { root ->
            val metas = root?.get("metas")
            if (metas == null || !metas.isArray) throw IOException("Cinemeta returned no catalog metas")
            val items = ArrayList<Media>()
            for (meta in metas) mediaFromNode(meta, text(meta, "type").equals("movie", true), false)?.let(items::add)
            sortCatalog(items, filters)
            items
        }
    }

    fun getMovie(imdbId: String?, callback: Callback) = getMeta("movie", imdbId, callback)
    fun getShow(imdbId: String?, callback: Callback) = getMeta("series", imdbId, callback)

    private fun getMeta(type: String, id: String?, callback: Callback) {
        if (id.isNullOrBlank()) {
            callback.onFailure(IOException("Missing Cinemeta id"))
            return
        }
        val encoded = URLEncoder.encode(id.trim(), "UTF-8").replace("+", "%20")
        request("meta/$type/$encoded.json", callback) { root ->
            val meta = root?.get("meta")
            val item = mediaFromNode(meta, text(meta, "type").equals("movie", true), true)
                ?: throw IOException("Cinemeta returned no metadata")
            arrayListOf(item)
        }
    }

    private fun request(path: String, callback: Callback, parse: (JsonNode?) -> ArrayList<Media>) {
        val base = ServiceEndpoints.catalog(context).toHttpUrlOrNull()
        val url = base?.let { (it.toString() + path).toHttpUrlOrNull() }
        if (url == null) {
            callback.onFailure(IOException("Invalid Cinemeta URL"))
            return
        }
        enqueue(Request.Builder().url(url).build(), object : okhttp3.Callback {
            override fun onFailure(call: Call, e: IOException) = callback.onFailure(e)
            override fun onResponse(call: Call, response: Response) {
                response.use {
                    try {
                        val body = it.body
                        if (!it.isSuccessful || body == null) {
                            callback.onFailure(IOException("Cinemeta returned HTTP ${it.code}"))
                            return
                        }
                        callback.onSuccess(parse(mapper.readTree(CatalogJson.read(body))))
                    } catch (e: Exception) {
                        callback.onFailure(if (e is IOException) e else IOException(e))
                    }
                }
            }
        })
    }

    interface Callback {
        fun onSuccess(items: ArrayList<Media>)
        fun onFailure(e: Exception)
    }

    companion object {
        @JvmStatic fun catalogPath(movies: Boolean, filters: MediaProvider.Filters?): String =
            CatalogPaths.catalog(movies, filters?.keywords, filters?.genre, filters?.page)

        @JvmStatic fun genres(movies: Boolean): List<Genre> = buildList {
            add(Genre("all", R.string.genre_all))
            add(Genre("Action", R.string.genre_action))
            if (movies) add(Genre("Adventure", R.string.genre_adventure))
            add(Genre("Animation", R.string.genre_animation))
            if (movies) add(Genre("Biography", R.string.genre_biography))
            add(Genre("Comedy", R.string.genre_comedy))
            add(Genre("Crime", R.string.genre_crime))
            add(Genre("Documentary", R.string.genre_documentary))
            add(Genre("Drama", R.string.genre_drama))
            add(Genre("Family", R.string.genre_family))
            add(Genre("Fantasy", R.string.genre_fantasy))
            if (!movies) add(Genre("Game-Show", R.string.genre_game_show))
            add(Genre("History", R.string.genre_history))
            add(Genre("Horror", R.string.genre_horror))
            add(Genre("Mystery", R.string.genre_mystery))
            if (!movies) add(Genre("Reality-TV", R.string.genre_reality))
            add(Genre("Romance", R.string.genre_romance))
            add(Genre("Sci-Fi", R.string.genre_sci_fi))
            add(Genre("Sport", R.string.genre_sport))
            if (!movies) add(Genre("Talk-Show", R.string.genre_talk_show))
            add(Genre("Thriller", R.string.genre_thriller))
            add(Genre("War", R.string.genre_war))
            add(Genre("Western", R.string.genre_western))
        }

        private fun text(node: JsonNode?, field: String) = node?.get(field)?.takeUnless { it.isNull }?.asText("")?.trim().orEmpty()
        private fun first(node: JsonNode?, vararg fields: String) = fields.firstNotNullOfOrNull {
            text(node, it).takeIf(String::isNotEmpty)
        }.orEmpty()
        private fun number(node: JsonNode?, vararg fields: String) = fields.firstNotNullOfOrNull {
            text(node, it).toIntOrNull()
        } ?: 0
        private fun genresText(node: JsonNode): String {
            val values = node.get("genres")?.takeIf { it.isArray } ?: node.get("genre")
            return values?.takeIf { it.isArray }?.map { it.asText("").trim() }?.filter(String::isNotEmpty)?.joinToString(", ").orEmpty()
        }
        private fun names(node: JsonNode, vararg fields: String): List<String> {
            for (field in fields) {
                val value = node.get(field) ?: continue
                val names = if (value.isArray) value.map { entry ->
                    if (entry.isObject) text(entry, "name") else entry.asText("").trim()
                } else value.asText("").split(",").map(String::trim)
                if (names.any(String::isNotEmpty)) return names.filter(String::isNotEmpty)
            }
            return emptyList()
        }
        private fun trailer(node: JsonNode): String {
            for ((field, key) in listOf("trailerStreams" to "ytId", "trailers" to "source")) {
                val id = text(node.get(field)?.takeIf { it.isArray && it.size() > 0 }?.get(0), key)
                if (id.isNotEmpty()) return "https://www.youtube.com/watch?v=$id"
            }
            return ""
        }
        private fun mediaFromNode(node: JsonNode?, movie: Boolean, includeEpisodes: Boolean): Media? {
            if (node == null || node.isNull) return null
            val item: Media = if (movie) Movie() else Show()
            item.imdbId = first(node, "imdb_id", "id")
            item.videoId = item.imdbId
            if (item.videoId.isNullOrEmpty()) return null
            item.title = first(node, "name", "title")
            item.originalLanguage = org.popcorntime.shared.LanguageCodes.normalize(first(node, "originalLanguage", "original_language"))
            item.year = first(node, "year", "releaseInfo")
            item.genre = genresText(node)
            item.rating = text(node, "imdbRating").ifEmpty { "-1" }
            item.ageRating = first(node, "certification", "rated", "ageRating").takeIf(String::isNotEmpty)
            val synopsis = first(node, "description", "overview")
            val runtime = text(node, "runtime")
            when (item) {
                is Movie -> { item.synopsis = synopsis; item.runtime = runtime }
                is Show -> { item.synopsis = synopsis; item.runtime = runtime }
            }
            item.image = text(node, "poster")
            item.fullImage = item.image.orEmpty().replace("/small/", "/medium/")
            item.headerImage = text(node, "background")
            if (item is Movie) {
                item.trailer = trailer(node)
                item.ageRating?.let { item.certification = it }
            }
            if (item is Show) {
                item.tvdbId = text(node, "tvdb_id")
                val videos = node.get("videos")?.takeIf { it.isArray }
                item.seasons = videos?.maxOfOrNull { number(it, "season") } ?: 0
                val status = text(node, "status")
                if (status.equals("ended", true)) item.status = Show.Status.ENDED
                else if (status.contains("cancel", true)) item.status = Show.Status.CANCELED
                else if (status.isNotEmpty()) item.status = Show.Status.CONTINUING
                if (includeEpisodes && videos != null) for (video in videos) {
                    val season = number(video, "season")
                    val episodeNumber = number(video, "episode", "number")
                    if (season <= 0 || episodeNumber <= 0) continue
                    val episode = Episode()
                    episode.ageRating = item.ageRating
                    episode.originalLanguage = item.originalLanguage
                    episode.showName = item.title
                    episode.imdbId = item.imdbId
                    episode.videoId = text(video, "id")
                    episode.title = first(video, "name", "title")
                    episode.overview = first(video, "description", "overview")
                    episode.season = season
                    episode.episode = episodeNumber
                    episode.image = text(video, "thumbnail")
                    episode.fullImage = episode.image
                    episode.headerImage = item.headerImage
                    episode.aired = 0
                    item.episodes.add(episode)
                }
            }
            AndroidCatalogDiscovery.remember(item, names(node, "genres", "genre"),
                names(node, "cast", "actors"), names(node, "director", "directors"))
            return item
        }
        private fun sortCatalog(items: ArrayList<Media>, filters: MediaProvider.Filters?) {
            val sort = filters?.sort ?: return
            if (sort == MediaProvider.Filters.Sort.POPULARITY || sort == MediaProvider.Filters.Sort.TRENDING) return
            val ascending = filters.order == MediaProvider.Filters.Order.ASC
            val comparator = Comparator<Media> { left, right ->
                val result = when (sort) {
                    MediaProvider.Filters.Sort.ALPHABET -> left.title.orEmpty().compareTo(right.title.orEmpty(), true)
                    MediaProvider.Filters.Sort.RATING -> (right.rating?.toFloatOrNull() ?: -1f).compareTo(left.rating?.toFloatOrNull() ?: -1f)
                    else -> year(right.year).compareTo(year(left.year))
                }
                if (sort == MediaProvider.Filters.Sort.ALPHABET) {
                    if (ascending) result else -result
                } else if (ascending) -result else result
            }
            items.sortWith(comparator)
        }
        private fun year(value: String?) = Regex("\\d{4}").find(value.orEmpty())?.value?.toIntOrNull() ?: 0
    }
}
