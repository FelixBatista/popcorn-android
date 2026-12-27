// SPDX-License-Identifier: GPL-3.0-or-later
package org.popcorntime.shared

/** Resolution labels used by the browser and native players. */
object StreamingResolution {
    private val dimensions = Regex("""(?:^|[^a-z0-9])(4320p?|2160p?|1440p?|1080p?|720p?|576p?|480p?|360p?|[1-9]\d{2,3}p|8k|4k|2k)(?![a-z0-9])""", RegexOption.IGNORE_CASE)

    fun height(label: String?): Int? {
        val text = label?.takeIf { it.isNotBlank() } ?: return null
        val match = dimensions.find(text)?.groupValues?.get(1)?.lowercase()
        return when (match) {
            "8k" -> 4320
            "4k" -> 2160
            "2k" -> 1440
            null -> if (text.contains("uhd", ignoreCase = true)) 2160 else null
            else -> match.removeSuffix("p").toIntOrNull()
        }
    }

    fun fromHeight(height: Int?): String? = when (height) {
        4320 -> "8K"
        2160 -> "4K"
        1440 -> "2K"
        null -> null
        else -> "${height}p"
    }

    fun fromLabel(label: String?): String? = fromHeight(height(label))
}

/** A conservative ordering for HTML video when codec information is only a label. */
object BrowserSourceCompatibility {
    fun rank(label: String?): Int {
        val text = label.orEmpty()
        fun matches(pattern: String) = Regex(pattern, RegexOption.IGNORE_CASE).containsMatchIn(text)
        val mp4 = matches("""\b(mp4|m4v)\b""")
        val avc = matches("""\b(h[ .-]?264|x[ .-]?264|avc)\b""")
        val newer = matches("""\b(h[ .-]?265|x[ .-]?265|hevc|av1)\b""")
        val mkv = matches("""\b(mkv|matroska)\b""")
        return when {
            mp4 && avc -> 4
            mp4 && !newer -> 3
            avc -> 2
            newer || mkv -> 0
            else -> 1
        }
    }
}
