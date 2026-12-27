package butter.droid.base.providers.media

import android.content.Context
import butter.droid.base.content.preferences.ServiceEndpoints
import butter.droid.base.providers.BaseProvider
import butter.droid.base.providers.media.models.Media
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import okhttp3.Call
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.popcorntime.shared.CatalogCodec
import java.io.IOException
import kotlin.math.roundToLong

/** Resolves Stremio-compatible streams for the Android catalog. */
class TorrentioProvider(context: Context, client: OkHttpClient, mapper: ObjectMapper) : BaseProvider(client, mapper) {
    private val context = context.applicationContext

    fun getMovieStreams(imdbId: String?, callback: Callback): Call? = request("movie", imdbId, callback)
    fun getEpisodeStreams(imdbId: String?, season: Int, episode: Int, callback: Callback): Call? =
        request("series", imdbId?.let { "$it:$season:$episode" }, callback)

    private fun request(type: String, videoId: String?, callback: Callback): Call? {
        val base = ServiceEndpoints.streams(context)?.toHttpUrlOrNull()
        if (base == null || videoId.isNullOrEmpty()) {
            callback.onFailure(IOException("Invalid Torrentio URL or video id"))
            return null
        }
        val url = base.newBuilder().addPathSegment("stream").addPathSegment(type)
            .addPathSegment("$videoId.json").build()
        return enqueue(Request.Builder().url(url).build(), object : okhttp3.Callback {
            override fun onFailure(call: Call, e: IOException) = callback.onFailure(e)
            override fun onResponse(call: Call, response: Response) {
                val parsed = try {
                    response.use {
                        val body = it.body
                        if (!it.isSuccessful || body == null) {
                            throw IOException("Torrentio returned HTTP ${it.code}")
                        }
                        parse(CatalogJson.read(body)).also { streams ->
                            if (streams.isEmpty()) throw IOException("Torrentio returned no streams")
                        }
                    }
                } catch (e: Exception) {
                    callback.onFailure(if (e is IOException) e else IOException(e))
                    return
                }
                callback.onSuccess(parsed)
            }
        })
    }

    private fun parse(response: String): List<Stream> {
        val nodes = mapper.readTree(response)?.get("streams")
        if (nodes == null || !nodes.isArray) return emptyList()
        val counts = mutableMapOf<String, Int>()
        return nodes.mapNotNull { node ->
            val hash = text(node, "infoHash").takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val filename = text(node.get("behaviorHints"), "filename")
            val index = node.path("fileIdx").asInt(-1)
            val selectedFile = if (index >= 0) "__pct_file_index:$index" else filename
            val title = text(node, "title")
            val name = text(node, "name")
            val quality = quality(name, title)
            val occurrence = (counts[quality] ?: 0) + 1
            counts[quality] = occurrence
            val label = if (occurrence == 1) quality else "$quality ($occurrence)"
            val description = "$title\n$name"
            fun count(vararg fields: String): Int? = fields.firstNotNullOfOrNull { field ->
                node.get(field)?.asInt(-1)?.takeIf { it >= 0 }
            }
            val torrent = Media.Torrent(magnet(node, hash, filename, title), selectedFile,
                count("seeders", "seeds") ?: TorrentioMetadata.knownSeedCount(description),
                count("peers", "leechers", "leeches") ?: TorrentioMetadata.knownPeerCount(description), hash,
                title.ifEmpty { filename }, quality, source(title), sizeBytes(title))
            Stream(label, torrent)
        }
    }

    private fun magnet(node: JsonNode, hash: String, filename: String, title: String): String {
        val direct = text(node, "url")
        if (direct.startsWith("magnet:")) return direct
        val sources = node.get("sources")?.takeIf { it.isArray }?.map { it.asText("") }?.toTypedArray() ?: emptyArray()
        return try { CatalogCodec.magnet(hash, filename, title, sources) }
        catch (e: IllegalArgumentException) { throw IOException("Invalid torrent hash", e) }
    }

    private fun quality(name: String, title: String): String {
        val lines = name.lines()
        val display = lines.getOrNull(1)?.takeIf { it.isNotBlank() } ?: name
        return StreamOptions.resolution("$display $title") ?: "Torrentio"
    }

    private fun sizeBytes(title: String): Long {
        val match = SIZE.find(title) ?: return 0
        val value = match.groupValues[1].toDoubleOrNull() ?: return 0
        val multiplier = when (match.groupValues[2].uppercase()) {
            "TB" -> 1024.0 * 1024 * 1024 * 1024
            "GB" -> 1024.0 * 1024 * 1024
            else -> 1024.0 * 1024
        }
        return (value * multiplier).roundToLong()
    }

    private fun source(title: String): String {
        val marker = title.indexOf('⚙')
        return if (marker < 0) "" else title.substring(marker + 1).trim().substringBefore('\n').trim()
    }

    interface Callback {
        fun onSuccess(streams: List<Stream>)
        fun onFailure(e: Exception)
    }

    class Stream(val quality: String, val torrent: Media.Torrent)

    private companion object {
        val SIZE = Regex("""💾\s*([0-9]+(?:\.[0-9]+)?)\s*(MB|GB|TB)""", RegexOption.IGNORE_CASE)
        fun text(node: JsonNode?, field: String) = node?.get(field)?.takeUnless { it.isNull }?.asText("")?.trim().orEmpty()
    }
}
