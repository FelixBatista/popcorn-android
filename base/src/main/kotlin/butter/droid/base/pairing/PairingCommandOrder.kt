// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.pairing

import java.util.concurrent.atomic.AtomicLong

/** Orders commands within the currently validated playback session. */
internal class PairingCommandOrder {
    private var session: String? = null
    private val last = mutableMapOf<String, Long>()

    // The caller must first check that session is the current player session.
    @Synchronized fun accept(session: String, peer: String, sequence: Long): Boolean {
        if (session.isBlank() || peer.isBlank() || sequence <= 0) return false
        if (this.session != session) {
            this.session = session
            last.clear()
        }
        val previous = last[peer]
        if (previous != null && sequence <= previous) return false
        if (previous == null && last.size >= 128) return false
        last[peer] = sequence
        return true
    }

    companion object {
        private val counter = AtomicLong()

        // A new process starts above its former sequence under a normal wall clock.
        fun next(): Long {
            while (true) {
                val old = counter.get()
                val next = maxOf(System.currentTimeMillis(), old + 1)
                if (counter.compareAndSet(old, next)) return next
            }
        }
    }
}
