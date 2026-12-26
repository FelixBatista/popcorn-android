// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.providers.subs

import android.content.Context
import butter.droid.base.content.preferences.Prefs
import butter.droid.base.providers.BaseProvider
import butter.droid.base.providers.media.models.Episode
import butter.droid.base.providers.media.models.Media
import butter.droid.base.providers.media.models.Movie
import butter.droid.base.subs.FormatASS
import butter.droid.base.subs.FormatSRT
import butter.droid.base.utils.FileUtils
import butter.droid.base.utils.PrefUtils
import butter.droid.base.utils.StorageUtils
import com.fasterxml.jackson.databind.ObjectMapper
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.Locale
import java.util.zip.GZIPInputStream
import java.util.zip.ZipInputStream

/** Subtitle lookup and bounded conversion of downloaded files to cached SRT. */
abstract class SubsProvider(
    context: Context, private val client: OkHttpClient, mapper: ObjectMapper,
) : BaseProvider(client, mapper) {
    private val context = context.applicationContext

    interface Callback {
        fun onSuccess(items: Map<String, String>?)
        fun onFailure(e: Exception?)
    }

    abstract fun getList(movie: Movie?, callback: Callback)
    abstract fun getList(episode: Episode?, callback: Callback)
    open fun isAvailable() = true

    open fun download(media: Media?, languageCode: String?, callback: okhttp3.Callback): Call? =
        downloadUrl(media, languageCode, media?.subtitles?.get(languageCode), null, callback)

    protected fun downloadUrl(
        media: Media?, languageCode: String?, url: String?, filename: String?, callback: okhttp3.Callback,
    ): Call? {
        val request = try {
            if (media == null || url.isNullOrEmpty()) null else Request.Builder().url(url).build()
        } catch (_: IllegalArgumentException) { null }
        if (request == null || media == null) {
            fail(callback, IOException("Invalid subtitle media or URL"))
            return null
        }
        val call = client.newCall(request)
        val destination = File(getStorageLocation(context), subtitleFileName(media, languageCode) + ".srt")
        if (destination.isFile) {
            val cached = Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(200).message("Cached subtitle").build()
            callback.onResponse(call, cached)
            return call
        }
        call.enqueue(object : okhttp3.Callback {
            override fun onFailure(call: Call, error: IOException) = callback.onFailure(call, error)
            override fun onResponse(call: Call, response: Response) {
                try {
                    response.use {
                        if (!it.isSuccessful) throw IOException("Subtitle returned HTTP ${it.code}")
                        val body = it.body ?: throw IOException("Empty subtitle response")
                        val name = filename ?: it.request.url.encodedPath
                        body.byteStream().use { input -> saveSubtitle(name, input, destination, languageCode) }
                    }
                } catch (error: IOException) {
                    callback.onFailure(call, error)
                    return
                } catch (error: RuntimeException) {
                    callback.onFailure(call, IOException("Unable to process subtitle", error))
                    return
                }
                // Consumers use the saved file. The network response is closed here.
                callback.onResponse(call, Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                    .code(200).message("Subtitle saved").build())
            }
        })
        return call
    }

    protected fun fail(callback: okhttp3.Callback, error: IOException, call: Call? = null) {
        // OkHttp's callback requires a Call even when validation failed before a request.
        val failed = call ?: client.newCall(Request.Builder().url("https://invalid.invalid/").build()).apply { cancel() }
        callback.onFailure(failed, error)
    }

    private fun saveSubtitle(name: String, input: InputStream, destination: File, language: String?) {
        val lower = name.lowercase(Locale.ROOT)
        when {
            lower.endsWith(".zip") -> ZipInputStream(input.buffered()).use { zip ->
                var skipped = 0L
                var entries = 0
                while (true) {
                    val entry = zip.nextEntry ?: throw IOException("Archive has no supported subtitle")
                    if (++entries > 128) throw IOException("Too many subtitle archive entries")
                    if (!entry.isDirectory && !entry.name.contains("_MACOSX") && supported(entry.name)) {
                        parseAndSave(entry.name, zip, destination, language)
                        break
                    }
                    val buffer = ByteArray(4096)
                    while (true) {
                        val count = zip.read(buffer)
                        if (count < 0) break
                        skipped += count
                        if (skipped > MAX_SKIPPED_BYTES) throw IOException("Subtitle archive exceeds the supported size")
                    }
                }
            }
            lower.endsWith(".gz") -> GZIPInputStream(input).use {
                parseAndSave(name.dropLast(3), it, destination, language)
            }
            else -> parseAndSave(name, input, destination, language)
        }
    }

    private fun parseAndSave(name: String, input: InputStream, destination: File, language: String?) {
        if (!supported(name)) throw IOException("Unsupported subtitle format")
        val lines = FileUtils.inputstreamToCharsetString(input, language).split(Regex("\\r?\\n")).toTypedArray()
        val parsed = when (name.substringAfterLast('.').lowercase(Locale.ROOT)) {
            "ass", "ssa" -> FormatASS().parseFile(name, lines)
            else -> FormatSRT().parseFile(name, lines)
        } ?: throw IOException("Unable to parse subtitle")
        FileUtils.saveStringFile(parsed.toSRT(), destination)
    }

    private fun supported(name: String) = name.substringAfterLast('.', "").lowercase(Locale.ROOT) in setOf("srt", "ssa", "ass")

    companion object {
        const val SUBTITLE_LANGUAGE_NONE = "no-subs"
        private const val MAX_SKIPPED_BYTES = 16L * 1024 * 1024

        @JvmStatic fun getStorageLocation(context: Context) =
            File(PrefUtils.get(context, Prefs.STORAGE_LOCATION, StorageUtils.getIdealCacheDirectory(context).toString()), "subs")

        @JvmStatic fun subtitleFileName(media: Media, languageCode: String?): String {
            val id = media.videoId?.replace(Regex("[^A-Za-z0-9._-]"), "_") ?: "video"
            val language = languageCode?.replace(Regex("[^A-Za-z0-9_-]"), "_") ?: "unknown"
            return "$id-$language"
        }
    }
}
