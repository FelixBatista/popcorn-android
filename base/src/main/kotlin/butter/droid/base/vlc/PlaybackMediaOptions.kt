// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.vlc

/** Selects a demuxer for HTTP MP4-family streams, where native MP4 preloading can delay playback. */
internal object PlaybackMediaOptions {
    fun useHttpAvformat(location: String): Boolean {
        if (!location.startsWith("http://", ignoreCase = true) &&
            !location.startsWith("https://", ignoreCase = true)) return false
        val path = location.substringAfter("://").substringAfter('/', "")
            .substringBefore('?').substringBefore('#')
        val filename = path.substringAfterLast('/')
        return listOf(".mp4", ".mov", ".m4v", ".3gp").any { filename.endsWith(it, ignoreCase = true) }
    }
}
