// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.utils

/** Converts filesystem paths to playback URIs while preserving supported URI schemes. */
object PlaybackLocation {
    fun normalize(location: String): String =
        if (listOf("file://", "content://", "http://", "https://").any {
                location.startsWith(it, ignoreCase = true)
            }) location else "file://$location"
}
