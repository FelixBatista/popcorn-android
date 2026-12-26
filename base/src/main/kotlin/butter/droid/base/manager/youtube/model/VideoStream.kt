// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.manager.youtube.model

class VideoStream(stream: String) {
    val url: String? = stream.split('&').mapNotNull { part ->
        val separator = part.indexOf('=')
        if (separator <= 0) null else part.substring(0, separator) to part.substring(separator + 1)
    }.toMap()["url"]
}
