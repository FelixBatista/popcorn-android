// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.pairing

import kotlin.math.abs

/** Commits a prepared handoff only after the destination confirms its position and state. */
internal class HandoffTransfer(
    private val transport: Transport,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
    private val wait: () -> Unit = { Thread.sleep(250) },
) {
    data class State(val session: String, val position: Long, val playing: Boolean, val canSeek: Boolean, val ready: Boolean)
    interface Transport {
        fun state(): State
        fun command(operation: String, session: String, position: Long? = null)
    }

    fun complete(session: String, position: Long, playing: Boolean) {
        require(session.isNotBlank() && position >= 0)
        fun state(): State = transport.state().also {
            check(it.session == session && it.ready && it.position >= 0) { "A sessão de destino mudou" }
        }
        fun awaitState(predicate: (State) -> Boolean) {
            val deadline = now() + 10_000
            do {
                if (predicate(state())) return
                wait()
            } while (now() < deadline)
            error("O destino não confirmou a reprodução")
        }
        try {
            val initial = state()
            check(!initial.playing) { "O destino já está reproduzindo" }
            if (abs(initial.position - position) > 1000) {
                check(initial.canSeek) { "O destino não permite buscar a posição" }
                transport.command("seek", session, position)
                awaitState { abs(it.position - position) <= 2000 }
            }
            if (playing) {
                transport.command("play", session)
                awaitState { it.playing }
            }
        } catch (error: Exception) {
            // A response can be lost after a command was delivered. Try to leave the target paused.
            runCatching { transport.command("pause", session) }
            throw error
        }
    }
}
