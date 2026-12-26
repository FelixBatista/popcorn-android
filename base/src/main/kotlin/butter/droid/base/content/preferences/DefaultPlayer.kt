// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.content.preferences

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.display.DisplayManager
import android.net.Uri
import android.os.Build
import android.view.Display
import butter.droid.base.ButterApplication
import butter.droid.base.providers.media.models.Episode
import butter.droid.base.providers.media.models.Media
import butter.droid.base.providers.subs.SubsProvider
import butter.droid.base.torrent.StreamInfo
import butter.droid.base.utils.LocaleUtils
import butter.droid.base.utils.PlaybackResumeStore
import butter.droid.base.utils.PrefUtils
import com.github.se_bastiaan.torrentstreamserver.TorrentStreamServer
import java.io.File

/** Builds external-player intents while retaining the stream's resume identity. */
object DefaultPlayer {
    private const val DELIMITER = "/-/"
    private const val VLC_PACKAGE = "org.videolan.vlc"

    @JvmStatic @Suppress("DEPRECATION")
    fun getVideoPlayerApps(): Map<String, String> {
        val manager = ButterApplication.getAppContext().packageManager
        val intents = listOf(
            Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse("file:///path/video.mp4"), "video/*"),
            Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse("content://video/video.mp4"), "video/mp4"),
            Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse("http://127.0.0.1/video.mp4"), "video/mp4"),
        )
        return buildMap {
            intents.forEach { intent ->
                manager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY).forEach { info ->
                    val activity = info.activityInfo ?: return@forEach
                    put(activity.name + DELIMITER + activity.packageName, info.loadLabel(manager).toString())
                }
            }
        }
    }

    @JvmStatic fun set(playerName: String, playerData: String) {
        val context = ButterApplication.getAppContext()
        val editor = PrefUtils.getPrefs(context).edit()
        if (playerName.isEmpty() || playerData.isEmpty()) {
            editor.remove(Prefs.DEFAULT_PLAYER).remove(Prefs.DEFAULT_PLAYER_NAME)
        } else {
            editor.putString(Prefs.DEFAULT_PLAYER_NAME, playerName).putString(Prefs.DEFAULT_PLAYER, playerData)
        }
        editor.apply()
    }

    @JvmStatic fun hasExternalDisplay(context: Context?): Boolean {
        if (context == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.JELLY_BEAN_MR1) return false
        val manager = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager ?: return false
        return manager.displays.any {
            it.displayId != Display.DEFAULT_DISPLAY &&
                (Build.VERSION.SDK_INT < Build.VERSION_CODES.KITKAT_WATCH || it.state != Display.STATE_OFF)
        }
    }

    @JvmStatic fun startVlc(media: Media?, subLanguage: String?, location: String?): Boolean =
        start(createVlcIntent(resumeInfo(media, subLanguage, location), location))

    @JvmStatic fun createVlcIntent(info: StreamInfo?, location: String?): Intent? =
        createBaseIntent(info, location)?.setPackage(VLC_PACKAGE)

    @JvmStatic fun createIntent(media: Media?, subLanguage: String?, location: String?): Intent? =
        createIntent(resumeInfo(media, subLanguage, location), location)

    @JvmStatic fun createIntent(info: StreamInfo?, location: String?): Intent? {
        val context = ButterApplication.getAppContext()
        val player = PrefUtils.get(context, Prefs.DEFAULT_PLAYER, "").split(DELIMITER)
        if (player.size < 2) return null
        return createBaseIntent(info, location)?.setClassName(player[1], player[0])
    }

    @JvmStatic fun start(media: Media?, subLanguage: String?, location: String?): Boolean =
        start(createIntent(media, subLanguage, location))

    @JvmStatic fun start(intent: Intent?): Boolean {
        if (intent == null) return false
        return try {
            ButterApplication.getAppContext().startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

    private fun resumeInfo(media: Media?, language: String?, location: String?) =
        StreamInfo(media, null, if (media == null) "" else "resume", "", language, "", location)

    private fun createBaseIntent(info: StreamInfo?, location: String?): Intent? {
        if (location.isNullOrEmpty()) return null
        val context = ButterApplication.getAppContext()
        val media = info?.getMedia()
        val language = info?.getSubtitleLanguage()
        val intent = Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(location), "video/*")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val title = if (media is Episode) {
            String.format(LocaleUtils.getCurrent(), "%s S%dE%d - %s", media.showName, media.season, media.episode, media.title)
        } else media?.title
        if (!title.isNullOrEmpty()) intent.putExtra("title", title).putExtra("filename", title)
        if (!media?.subtitles.isNullOrEmpty() && language != null && language != "no-subs") {
            TorrentStreamServer.getInstance().setStreamSrtSubtitle(
                File(SubsProvider.getStorageLocation(context), "${media?.videoId}-$language.srt")
            )
            val extension = location.lastIndexOf('.')
            if (extension > 0) {
                intent.putExtra("subs", arrayOf(Uri.parse(location.substring(0, extension) + ".srt")))
                intent.putExtra("subs.name", arrayOf(LocaleUtils.toLocale(language).displayLanguage))
            }
        }
        val resume = if (info == null) StreamInfo.forVideo(null, location) else StreamInfo(
            media, null, info.getTorrentUrl(), info.getTorrentFile(), language, info.getQuality(), location
        )
        val position = PlaybackResumeStore.get(context, resume)
        intent.putExtra("from_start", false)
        if (position > 0L) intent.putExtra("position", position)
        return intent
    }
}
