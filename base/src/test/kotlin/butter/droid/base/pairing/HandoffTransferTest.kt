// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.pairing

import org.junit.Assert.*
import org.junit.Test

class HandoffTransferTest {
    private class Target : HandoffTransfer.Transport {
        var current = HandoffTransfer.State("session", 1000, false, true, true)
        val commands = mutableListOf<String>()
        var failPlay = false
        var pending: Long? = null
        override fun state() = current
        override fun command(operation: String, session: String, position: Long?) {
            check(current.session == session)
            commands.add(operation)
            when (operation) {
                "seek" -> pending = position
                "play" -> { current = current.copy(playing = true); if (failPlay) error("lost response") }
                "pause" -> current = current.copy(playing = false)
            }
        }
        fun tick() { pending?.let { current = current.copy(position = it); pending = null } }
    }

    private fun transfer(target: Target): HandoffTransfer {
        var time = 0L
        return HandoffTransfer(target, { time }, { time += 250; target.tick() })
    }

    @Test fun confirmsSeekBeforePlayingAndPreservesPausedIntent() {
        val playing = Target()
        transfer(playing).complete("session", 20_000, true)
        assertEquals(listOf("seek", "play"), playing.commands)
        assertEquals(20_000L, playing.current.position)
        assertTrue(playing.current.playing)
        val paused = Target()
        transfer(paused).complete("session", 20_000, false)
        assertEquals(listOf("seek"), paused.commands)
        assertFalse(paused.current.playing)
    }

    @Test fun pausesTargetWhenPlayAcknowledgementIsLost() {
        val target = Target().apply { failPlay = true }
        assertTrue(runCatching { transfer(target).complete("session", 1000, true) }.isFailure)
        assertEquals(listOf("play", "pause"), target.commands)
        assertFalse(target.current.playing)
    }

    @Test fun neverControlsAReplacementSessionOrUnseekableTarget() {
        val changed = Target().apply { current = current.copy(session = "replacement") }
        assertTrue(runCatching { transfer(changed).complete("session", 1000, true) }.isFailure)
        assertTrue(changed.commands.isEmpty())
        val unseekable = Target().apply { current = current.copy(canSeek = false) }
        assertTrue(runCatching { transfer(unseekable).complete("session", 20_000, true) }.isFailure)
        assertFalse(unseekable.current.playing)
    }
}
