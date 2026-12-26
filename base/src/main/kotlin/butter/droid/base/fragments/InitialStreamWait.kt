// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.fragments

/** Tracks progress during the initial torrent handshake, before a player exists. */
internal class InitialStreamWait {
    enum class Stage { NONE, NOTICE, RETRY }
    private var lastAdvance = 0L
    private var verified = 0L

    fun reset(now: Long) { lastAdvance = now; verified = 0 }

    fun observe(bytes: Long, now: Long): Boolean {
        if (bytes <= verified) return false
        verified = bytes
        lastAdvance = now
        return true
    }

    fun stage(now: Long): Stage = when {
        now - lastAdvance >= 30_000 -> Stage.RETRY
        now - lastAdvance >= 5_000 -> Stage.NOTICE
        else -> Stage.NONE
    }
}
