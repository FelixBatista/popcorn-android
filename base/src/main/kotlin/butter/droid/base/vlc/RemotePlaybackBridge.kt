// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.vlc

import android.os.Handler
import android.os.Looper
import org.popcorntime.shared.LibraryKey
import java.util.UUID
import java.util.concurrent.CopyOnWriteArraySet

/** Main-thread playback commands for an explicitly authorized local controller. */
object RemotePlaybackBridge {
    data class State(
        val sessionId: String,
        val mediaId: String?,
        val positionMs: Long,
        val durationMs: Long?,
        val playing: Boolean,
        val canSeek: Boolean,
        val ready: Boolean,
        val profileId: String,
        val mediaKey: LibraryKey? = null,
        val editionId: String? = null,
    )

    private data class Controller(
        val id: String,
        val valid: () -> Boolean,
        val play: () -> Unit,
        val pause: () -> Unit,
        val seek: (Long) -> Unit,
        val position: () -> Long,
    )

    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArraySet<(State?) -> Unit>()
    @Volatile private var state: State? = null
    private var controller: Controller? = null

    fun snapshot(): State? = state

    fun capture(): State? {
        check(Looper.myLooper() == Looper.getMainLooper())
        val current = state ?: return null
        val owner = currentController(current.sessionId) ?: return null
        val position = runCatching { owner.position() }.getOrNull() ?: return current
        return current.copy(positionMs = position.coerceAtLeast(0))
    }

    fun addListener(listener: (State?) -> Unit) {
        listeners.add(listener)
        onMain { if (listener in listeners) listener(state) }
    }

    fun removeListener(listener: (State?) -> Unit) { listeners.remove(listener) }

    fun play(sessionId: String) = onMain { currentController(sessionId)?.play?.invoke() }
    fun pause(sessionId: String) = onMain { currentController(sessionId)?.pause?.invoke() }
    fun seek(sessionId: String, positionMs: Long) = onMain {
        val current = state
        val owner = currentController(sessionId)
        if (owner != null && current?.sessionId == sessionId && current.canSeek) {
            owner.seek(positionMs.coerceIn(0, current.durationMs ?: 0))
        }
    }

    fun invalidateProfile() = onMain {
        controller?.takeUnless { it.valid() }?.let(::pauseAndDetach)
    }

    private fun pauseAndDetach(owner: Controller) {
        runCatching { owner.pause() }
        detach(owner.id)
    }

    private fun currentController(id: String): Controller? {
        val owner = controller?.takeIf { it.id == id } ?: return null
        if (!owner.valid()) { pauseAndDetach(owner); return null }
        return owner
    }

    internal fun attach(valid: () -> Boolean, play: () -> Unit, pause: () -> Unit, seek: (Long) -> Unit,
                        position: () -> Long = { state?.positionMs ?: 0L }): String {
        check(Looper.myLooper() == Looper.getMainLooper())
        val id = UUID.randomUUID().toString()
        controller = Controller(id, valid, play, pause, seek, position)
        state = null
        return id
    }

    internal fun publish(value: State) {
        check(Looper.myLooper() == Looper.getMainLooper())
        if (currentController(value.sessionId) == null || state == value) return
        state = value
        listeners.forEach { it(value) }
    }

    internal fun detach(id: String) {
        check(Looper.myLooper() == Looper.getMainLooper())
        if (controller?.id != id) return
        controller = null
        state = null
        listeners.forEach { it(null) }
    }

    private fun onMain(action: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) action() else main.post(action)
    }
}
