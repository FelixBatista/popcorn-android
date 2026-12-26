// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.subs

import android.content.Context
import android.os.Handler
import android.os.Looper
import butter.droid.base.providers.media.models.Episode
import butter.droid.base.providers.media.models.Media
import butter.droid.base.providers.media.models.Movie
import butter.droid.base.providers.subs.SubsProvider
import butter.droid.base.torrent.StreamInfo
import butter.droid.base.utils.FileUtils
import okhttp3.Call
import okhttp3.Response
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.lang.ref.WeakReference
import java.util.concurrent.Executors

/** Resolves, downloads and parses subtitles without retaining a player activity. */
class SubtitleDownloader(
    private val provider: SubsProvider, context: Context, info: StreamInfo, private var language: String,
) {
    private val context = WeakReference(context)
    private val media = requireNotNull(info.getMedia()) { "Stream media is required" }
    private var listener: WeakReference<ISubtitleDownloaderListener>? = null
    private val main = Handler(Looper.getMainLooper())

    init { require(language != SubsProvider.SUBTITLE_LANGUAGE_NONE) { "A subtitle language is required" } }

    fun interface ISubtitleDownloaderListener {
        fun onSubtitleDownloadCompleted(isSuccessful: Boolean, subtitleFile: TimedTextObject?)
    }

    fun setSubtitleDownloaderListener(value: ISubtitleDownloaderListener) { listener = WeakReference(value) }

    fun downloadSubtitle() {
        checkNotNull(listener) { "Set a subtitle listener before downloading" }
        if (context.get() == null) return
        if (media.subtitles?.containsKey(language) == true) {
            downloadResolved()
            return
        }
        if (!provider.isAvailable()) { failed(); return }
        val lookup = object : SubsProvider.Callback {
            override fun onSuccess(items: Map<String, String>?) {
                if (items == null || !items.containsKey(language)) { failed(); return }
                media.subtitles = items.toMutableMap()
                downloadResolved()
            }
            override fun onFailure(e: Exception?) = failed()
        }
        when (media) {
            is Movie -> provider.getList(media, lookup)
            is Episode -> provider.getList(media, lookup)
            else -> failed()
        }
    }

    private fun downloadResolved() {
        provider.download(media, language, object : okhttp3.Callback {
            override fun onFailure(call: Call, error: IOException) = failed()
            override fun onResponse(call: Call, response: Response) {
                val current = context.get() ?: return
                try { parseSubtitle(getDownloadedSubtitleFile(current, media, language)) }
                catch (_: FileNotFoundException) { failed() }
            }
        })
    }

    fun parseSubtitle(file: File) {
        val target = checkNotNull(listener) { "Set a subtitle listener before parsing" }
        val selected = language
        PARSER.execute {
            val parsed = try {
                file.inputStream().use {
                    FormatSRT().parseFile(file.toString(), FileUtils.inputstreamToCharsetString(it, selected).split('\n').toTypedArray())
                }
            } catch (_: IOException) { null } catch (_: RuntimeException) { null }
            main.post { target.get()?.onSubtitleDownloadCompleted(parsed != null, parsed) }
        }
    }

    private fun failed() {
        language = SubsProvider.SUBTITLE_LANGUAGE_NONE
        main.post { listener?.get()?.onSubtitleDownloadCompleted(false, null) }
    }

    companion object {
        private val PARSER = Executors.newSingleThreadExecutor()

        @JvmStatic @Throws(FileNotFoundException::class)
        fun getDownloadedSubtitleFile(context: Context, media: Media, language: String): File {
            require(language != SubsProvider.SUBTITLE_LANGUAGE_NONE) { "A subtitle language is required" }
            val file = File(SubsProvider.getStorageLocation(context), SubsProvider.subtitleFileName(media, language) + ".srt")
            if (!file.isFile) throw FileNotFoundException("Subtitle file does not exist")
            return file
        }
    }
}
