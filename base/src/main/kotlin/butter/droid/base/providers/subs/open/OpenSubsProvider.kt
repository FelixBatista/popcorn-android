// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.providers.subs.open

import android.content.Context
import butter.droid.base.content.preferences.ServiceEndpoints
import butter.droid.base.providers.media.models.Episode
import butter.droid.base.providers.media.models.Media
import butter.droid.base.providers.media.models.Movie
import butter.droid.base.providers.subs.SubsProvider
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import okhttp3.Call
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.Locale

/** Resolves OpenSubtitles file IDs only when a subtitle is selected. */
class OpenSubsProvider(context: Context, client: OkHttpClient, mapper: ObjectMapper) :
    SubsProvider(context, client, mapper) {
    private val context = context.applicationContext
    // API credentials must never be forwarded to a redirected host.
    private val apiClient = client.newBuilder().followRedirects(false).followSslRedirects(false).build()

    override fun isAvailable() = ServiceEndpoints.subtitleKey(context).isNotEmpty()

    override fun getList(movie: Movie?, callback: SubsProvider.Callback) = search(movie?.imdbId, 0, 0, callback)

    override fun getList(episode: Episode?, callback: SubsProvider.Callback) {
        if (episode == null || episode.season <= 0 || episode.episode <= 0) {
            callback.onFailure(IOException("Missing episode identity"))
            return
        }
        search(episode.imdbId, episode.season, episode.episode, callback)
    }

    private fun search(imdbId: String?, season: Int, episode: Int, callback: SubsProvider.Callback) {
        val id = numericImdbId(imdbId)
        if (!isAvailable() || id == null) {
            callback.onFailure(IOException("OpenSubtitles API key or IMDb ID missing"))
            return
        }
        val url = (API + "subtitles").toHttpUrl().newBuilder().apply {
            if (season > 0) {
                addQueryParameter("episode_number", episode.toString())
                addQueryParameter("parent_imdb_id", id)
                addQueryParameter("season_number", season.toString())
            } else addQueryParameter("imdb_id", id)
        }.build()
        request(Request.Builder().url(url), object : okhttp3.Callback {
            override fun onFailure(call: Call, error: IOException) = callback.onFailure(error)
            override fun onResponse(call: Call, response: Response) {
                val result = try { response.use { parseSubtitles(readResponse(it)) } }
                catch (error: IOException) { callback.onFailure(error); return }
                catch (error: RuntimeException) { callback.onFailure(error); return }
                callback.onSuccess(result)
            }
        })
    }

    override fun download(media: Media?, languageCode: String?, callback: okhttp3.Callback): Call? {
        val value = media?.subtitles?.get(languageCode)
        if (value == null || !value.startsWith(FILE_PREFIX)) return super.download(media, languageCode, callback)
        val fileId = value.removePrefix(FILE_PREFIX)
        if (!isAvailable() || !fileId.matches(Regex("[0-9]+"))) {
            fail(callback, IOException("Invalid OpenSubtitles file ID or API key"))
            return null
        }
        val body = """{"file_id":$fileId,"sub_format":"srt"}""".toRequestBody(JSON)
        return request(Request.Builder().url(API + "download").post(body), object : okhttp3.Callback {
            override fun onFailure(call: Call, error: IOException) = callback.onFailure(call, error)
            override fun onResponse(call: Call, response: Response) {
                val link = try {
                    response.use { readResponse(it).path("link").asText("").toHttpUrlOrNull() }
                        ?.takeIf { it.isHttps && it.username.isEmpty() && it.password.isEmpty() }
                        ?: throw IOException("Invalid subtitle download link")
                } catch (error: IOException) { callback.onFailure(call, error); return }
                catch (error: RuntimeException) { callback.onFailure(call, IOException(error)); return }
                downloadUrl(media, languageCode, link.toString(), "subtitle.srt", callback)
            }
        })
    }

    private fun request(builder: Request.Builder, callback: okhttp3.Callback): Call {
        val request = builder.header("Api-Key", ServiceEndpoints.subtitleKey(context))
            .header("User-Agent", USER_AGENT).header("Accept", "application/json").tag(javaClass).build()
        return apiClient.newCall(request).also { it.enqueue(callback) }
    }

    private fun readResponse(response: Response): JsonNode {
        val body = response.body
        if (!response.isSuccessful || body == null) throw IOException("OpenSubtitles returned HTTP ${response.code}")
        val source = body.source()
        if (source.request(MAX_JSON_BYTES + 1)) throw IOException("OpenSubtitles response exceeds the supported size")
        return mapper.readTree(source.inputStream()) ?: throw IOException("Empty OpenSubtitles response")
    }

    companion object {
        private const val API = "https://api.opensubtitles.com/api/v1/"
        private const val USER_AGENT = "PopcornTimeAndroid v0.3.6"
        private const val FILE_PREFIX = "opensubtitles-file:"
        private const val MAX_JSON_BYTES = 2L * 1024 * 1024
        private val JSON = "application/json".toMediaType()

        @JvmStatic fun numericImdbId(value: String?): String? {
            val id = value?.trim()?.lowercase(Locale.US)?.removePrefix("tt") ?: return null
            return if (id.matches(Regex("[0-9]+"))) id.replaceFirst(Regex("^0+(?!$)"), "") else null
        }

        @JvmStatic fun parseSubtitles(root: JsonNode): Map<String, String> {
            val result = linkedMapOf<String, String>()
            val scores = mutableMapOf<String, Int>()
            val rows = root.path("data")
            if (!rows.isArray) return result
            for (row in rows) {
                val attributes = row.path("attributes")
                val language = attributes.path("language").asText("").lowercase(Locale.US)
                val files = attributes.path("files")
                if (!language.matches(Regex("[a-z]{2,3}(-[a-z]{2})?")) || !files.isArray || files.size() == 0) continue
                val id = files[0].path("file_id").asLong(0)
                val score = attributes.path("download_count").asInt(0)
                if (id > 0 && score > (scores[language] ?: -1)) {
                    result[language] = "$FILE_PREFIX$id"
                    scores[language] = score
                }
            }
            return result
        }
    }
}
