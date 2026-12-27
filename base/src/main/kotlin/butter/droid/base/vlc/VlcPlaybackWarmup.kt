// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.vlc

import android.content.Context
import android.os.Handler
import android.os.Looper
import butter.droid.base.content.preferences.DefaultPlayer
import butter.droid.base.content.preferences.Prefs
import butter.droid.base.torrent.StreamInfo
import butter.droid.base.utils.PrefUtils
import org.videolan.libvlc.LibVLC
import timber.log.Timber
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/** Monotonic startup timings. Only fixed stage names and elapsed times are logged. */
internal class PlaybackStartupTrace {
    private val started = System.nanoTime()
    private val recorded = mutableSetOf<String>()

    fun mark(stage: String) = markAt(stage, System.nanoTime())

    @Synchronized fun markAt(stage: String, time: Long) {
        if (!recorded.add(stage)) return
        val elapsedMs = ((time - started) / 1_000_000).coerceAtLeast(0)
        Timber.i("Playback startup %s elapsed=%dms", stage, elapsedMs)
    }
}

/** Owns an unbound LibVLC until a matching player takes ownership or the reservation expires. */
internal object VlcPlaybackWarmup {
    internal data class Key(private val profile: String, private val source: String, private val file: String?) {
        override fun toString() = "Playback key"
    }
    internal class Prepared(val vlc: LibVLC, val trace: PlaybackStartupTrace)
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { task ->
        Thread(task, "vlc-startup").apply { isDaemon = true }
    }
    private val handoff = AsyncResourceHandoff<Key, Prepared>(worker, Executor { main.post(it) }) { it.vlc.release() }

    internal fun key(profile: String, info: StreamInfo?): Key? =
        info?.getTorrentUrl()?.takeIf { it.isNotBlank() }?.let { Key(profile, it, info.getTorrentFile()) }

    /** The external route can fall back to the internal player, which still initializes asynchronously. */
    fun shouldPrepare(context: Context): Boolean =
        PrefUtils.get(context, Prefs.DEFAULT_PLAYER, "").isBlank() && !DefaultPlayer.hasExternalDisplay(context)

    fun prepare(context: Context, key: Key, trace: PlaybackStartupTrace): AsyncResourceHandoff.Ticket<Key, Prepared> {
        val app = context.applicationContext
        return handoff.prepare(key) { create(app, trace) }
    }

    fun handoff(ticket: AsyncResourceHandoff.Ticket<Key, Prepared>) {
        if (handoff.handoff(ticket)) main.postDelayed({ handoff.expireIfUnclaimed(ticket) }, HANDOFF_TIMEOUT_MS)
    }

    fun claim(
        context: Context, key: Key?, trace: PlaybackStartupTrace, callback: (Prepared?) -> Unit,
    ): AsyncResourceHandoff.Ticket<Key, Prepared> {
        val app = context.applicationContext
        return handoff.claim(key, { create(app, trace) }, callback)
    }

    fun cancel(ticket: AsyncResourceHandoff.Ticket<Key, Prepared>) = handoff.cancel(ticket)

    fun discard(prepared: Prepared) { worker.execute { prepared.vlc.release() } }

    private fun create(app: Context, trace: PlaybackStartupTrace): Prepared {
        trace.mark("vlc_initialization_started")
        val vlc = VLCInstance.get(app)
        trace.mark("vlc_initialized")
        return Prepared(vlc, trace)
    }

    private const val HANDOFF_TIMEOUT_MS = 30_000L
}
