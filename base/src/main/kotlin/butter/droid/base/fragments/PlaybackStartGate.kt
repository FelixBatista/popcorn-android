// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.fragments

/** The player can start as soon as the stream URL is ready. Subtitles are optional. */
internal class PlaybackStartGate {
    private var location: String? = null

    fun serverReady(value: String?) { location = value?.takeIf { it.isNotEmpty() } }
    fun getLocation(): String? = location
}
