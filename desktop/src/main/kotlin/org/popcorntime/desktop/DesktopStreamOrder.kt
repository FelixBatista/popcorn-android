// SPDX-License-Identifier: GPL-3.0-or-later
package org.popcorntime.desktop

import org.popcorntime.shared.StreamSource
import java.net.URLDecoder
import java.util.Locale

/** Order the complete version list independently of automatic playback eligibility. */
object DesktopStreamOrder {
    private val hash = Regex("""(?i)(?:[?&]xt=urn:btih:)([a-z0-9]{32,40})(?:&|$)""")

    fun torrentId(source: StreamSource): String {
        val decoded = runCatching { URLDecoder.decode(source.location, "UTF-8") }.getOrDefault(source.location)
        return hash.find(decoded)?.groupValues?.get(1)?.lowercase(Locale.ROOT) ?: source.location
    }

    fun identity(source: StreamSource): String =
        torrentId(source) + "|" + (source.fileIndex?.toString() ?: source.filename.orEmpty())

    fun order(sources: List<StreamSource>): List<StreamSource> =
        sources.sortedWith(compareByDescending<StreamSource> { it.seeds?.takeIf { count -> count >= 0 } ?: -1 }
            .thenBy(::identity)).distinctBy(::identity)
}
