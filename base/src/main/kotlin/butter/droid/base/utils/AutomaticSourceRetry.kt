// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.utils

import java.net.URLDecoder
import java.util.Locale

/** Keeps retries bounded and treats magnets with different trackers as the same file. */
internal object AutomaticSourceRetry {
    const val MAX_ATTEMPTS = 3
    private val hash = Regex("""(?i)(?:[?&]xt=urn:btih:)([a-z0-9]{32,40})(?:&|$)""")

    fun key(url: String?, file: String?): String {
        val raw = url.orEmpty()
        val decoded = runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw)
        val torrent = hash.find(decoded)?.groupValues?.get(1)?.lowercase(Locale.ROOT) ?: raw
        return torrent + "|" + file.orEmpty()
    }
}
