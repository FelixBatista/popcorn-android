// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.utils

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.widget.Toast
import butter.droid.base.R
import butter.droid.base.providers.media.models.Show
import butter.droid.base.torrent.StreamInfo
import java.util.UUID

/** Carries a reversible source change through the existing loading and player activities. */
object SourceSwitch {
    private const val PREFS = "source-switch"
    private const val TOKEN = "source-switch.token"
    private const val PROFILE = "source-switch.profile"
    private const val LOADER = "source-switch.loader"
    private const val INFO = "source-switch.info"
    private const val SHOW = "source-switch.show"
    private const val POSITION = "source-switch.position"
    private const val PAUSED = "source-switch.paused"
    private const val PREVIOUS_URL = "source-switch.previous-url"
    private const val PREVIOUS_FILE = "source-switch.previous-file"
    private const val PREVIOUS_QUALITY = "source-switch.previous-quality"
    private const val PREVIOUS_POSITION = "source-switch.previous-position"
    private val loaders = setOf(
        "butter.droid.activities.StreamLoadingActivity",
        "butter.droid.tv.activities.TVStreamLoadingActivity",
    )

    fun launch(
        activity: Activity, loader: Class<out Activity>, selected: StreamInfo, previous: StreamInfo,
        show: Show?, position: Long, previousPosition: Long, profile: String, paused: Boolean,
    ): Boolean {
        if (!ManualSources.isStreaming(previous)) return false
        if (loader.name !in loaders || LibraryStore.activeProfileId(activity) != profile) return false
        val token = UUID.randomUUID().toString()
        val preferences = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!preferences.edit().putString("pending", token).commit()) return false
        val intent = createIntent(activity, loader.name, selected, previous, show, position, previousPosition, profile, token, paused)
        val started = runCatching { activity.startActivity(intent) }.isSuccess
        // The mobile loader releases the old player before opening the new source.
        if (started && loader.name != "butter.droid.activities.StreamLoadingActivity") activity.finish()
        if (!started) clearToken(activity, token)
        return started
    }

    internal fun createIntent(
        context: Context, loader: String, selected: StreamInfo, previous: StreamInfo,
        show: Show?, position: Long, previousPosition: Long, profile: String, token: String, paused: Boolean = false,
    ): Intent = Intent().setClassName(context, loader).apply {
        putExtra(TOKEN, token)
        putExtra(PROFILE, profile)
        putExtra(LOADER, loader)
        putExtra(INFO, selected)
        putExtra(SHOW, show?.forPlayback())
        putExtra(POSITION, position.coerceAtLeast(0))
        putExtra(PAUSED, paused)
        putExtra(PREVIOUS_URL, previous.getTorrentUrl())
        putExtra(PREVIOUS_FILE, previous.getTorrentFile())
        putExtra(PREVIOUS_QUALITY, previous.getQuality())
        putExtra(PREVIOUS_POSITION, previousPosition.coerceAtLeast(0))
    }

    @Suppress("DEPRECATION")
    fun info(intent: Intent): StreamInfo? = intent.getParcelableExtra(INFO)

    @Suppress("DEPRECATION")
    fun show(intent: Intent): Show? = intent.getParcelableExtra(SHOW)

    fun valid(context: Context, intent: Intent): Boolean {
        val token = intent.getStringExtra(TOKEN) ?: return listOf(
            TOKEN, PROFILE, LOADER, INFO, SHOW, POSITION, PAUSED, PREVIOUS_URL, PREVIOUS_FILE, PREVIOUS_QUALITY, PREVIOUS_POSITION,
        ).none(intent::hasExtra)
        val profile = intent.getStringExtra(PROFILE) ?: return false
        return profile == LibraryStore.activeProfileId(context) &&
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("pending", null) == token
    }

    fun hasPosition(intent: Intent) = intent.hasExtra(POSITION)
    fun position(intent: Intent) = intent.getLongExtra(POSITION, 0).coerceAtLeast(0)
    fun startPaused(intent: Intent) = intent.getBooleanExtra(PAUSED, false)
    fun hasPrevious(intent: Intent) = intent.getStringExtra(PREVIOUS_URL)?.isNotBlank() == true

    /** Starts the embedded player with the explicit position, including an explicit zero. */
    fun startPlayerIfNeeded(
        activity: Activity, player: Class<out Activity>, infoKey: String, showKey: String, info: StreamInfo,
    ): Boolean {
        val source = activity.intent
        if (!hasPosition(source)) return false
        if (!valid(activity, source)) {
            activity.finish()
            return true
        }
        val target = Intent(activity, player).apply {
            putExtra(infoKey, info)
            putExtra(showKey, show(source))
            putExtra("resume_position", position(source))
            copyState(source, this)
        }
        activity.startActivity(target)
        activity.finish()
        return true
    }

    /** Reopens the previous source once. The replacement loader carries no further fallback. */
    fun restore(activity: Activity, current: StreamInfo, beforeRestore: () -> Unit = {}): Boolean {
        val source = activity.intent
        val url = source.getStringExtra(PREVIOUS_URL)?.takeIf { it.isNotBlank() } ?: return false
        val loader = source.getStringExtra(LOADER)?.takeIf { it in loaders }
        if (!valid(activity, source) || loader == null) {
            source.getStringExtra(TOKEN)?.let { clearToken(activity, it) }
            activity.finish()
            return true
        }
        val target = restoreIntent(activity, source, current) ?: return false
        beforeRestore()
        Toast.makeText(activity, R.string.player_source_restoring, Toast.LENGTH_SHORT).show()
        activity.finish()
        val started = runCatching { activity.startActivity(target) }.isSuccess
        if (!started) source.getStringExtra(TOKEN)?.let { clearToken(activity, it) }
        return true
    }

    internal fun restoreIntent(context: Context, source: Intent, current: StreamInfo): Intent? {
        val url = source.getStringExtra(PREVIOUS_URL)?.takeIf { it.isNotBlank() } ?: return null
        val loader = source.getStringExtra(LOADER)?.takeIf { it in loaders } ?: return null
        val previous = current.withSource(url, source.getStringExtra(PREVIOUS_FILE), source.getStringExtra(PREVIOUS_QUALITY))
        return Intent().setClassName(context, loader).apply {
            copyState(source, this)
            removeExtra(PREVIOUS_URL)
            removeExtra(PREVIOUS_FILE)
            removeExtra(PREVIOUS_QUALITY)
            removeExtra(PREVIOUS_POSITION)
            putExtra(INFO, previous)
            putExtra(POSITION, source.getLongExtra(PREVIOUS_POSITION, 0).coerceAtLeast(0))
        }
    }

    /** A successful first playback commits the change and releases the rollback token. */
    fun confirm(activity: Activity): Boolean {
        val intent = activity.intent
        val token = intent.getStringExtra(TOKEN) ?: return false
        if (!valid(activity, intent)) return false
        val restarted = hasPrevious(intent) && intent.getLongExtra(POSITION, 0) == 0L &&
            intent.getLongExtra(PREVIOUS_POSITION, 0) > 0
        clearToken(activity, token)
        for (key in listOf(TOKEN, PROFILE, LOADER, SHOW, POSITION, PAUSED, PREVIOUS_URL, PREVIOUS_FILE, PREVIOUS_QUALITY, PREVIOUS_POSITION))
            intent.removeExtra(key)
        return restarted
    }

    @Suppress("DEPRECATION")
    private fun copyState(from: Intent, to: Intent) {
        for (key in listOf(TOKEN, PROFILE, LOADER, SHOW, POSITION, PAUSED, PREVIOUS_URL, PREVIOUS_FILE, PREVIOUS_QUALITY, PREVIOUS_POSITION)) {
            if (from.hasExtra(key)) when (val value = from.extras?.get(key)) {
                is String -> to.putExtra(key, value)
                is Long -> to.putExtra(key, value)
                is Boolean -> to.putExtra(key, value)
                is Show -> to.putExtra(key, value)
            }
        }
    }

    private fun clearToken(context: Context, token: String) {
        val preferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (preferences.getString("pending", null) == token) preferences.edit().remove("pending").apply()
    }
}
