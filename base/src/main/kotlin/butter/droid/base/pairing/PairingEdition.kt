// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.pairing

import java.security.MessageDigest
import java.net.URLDecoder

/** An opaque identifier for a torrent and its selected file. No URI or filename is sent. */
internal object PairingEdition {
    private val hash = Regex("[0-9a-fA-F]{40}")
    private val base32 = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"

    fun from(url: String?, file: String?): String? {
        if (url == null || !url.startsWith("magnet:?", ignoreCase = true) || file.isNullOrBlank()) return null
        val topic = url.substringAfter('?').split('&').firstNotNullOfOrNull { part ->
            val name = part.substringBefore('=')
            if (!name.equals("xt", true)) return@firstNotNullOfOrNull null
            val value = runCatching { URLDecoder.decode(part.substringAfter('=', ""), "UTF-8") }.getOrNull()
                ?: return@firstNotNullOfOrNull null
            if (!value.startsWith("urn:btih:", true)) return@firstNotNullOfOrNull null
            normalizeHash(value.substring(9))
        } ?: return null
        val selector = MessageDigest.getInstance("SHA-256").digest(file.trim().toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 255) }
        return "$topic:$selector"
    }

    fun valid(value: String?) = value != null && Regex("[0-9a-f]{40}:[0-9a-f]{64}").matches(value)

    private fun normalizeHash(value: String): String? {
        if (hash.matches(value)) return value.lowercase(java.util.Locale.ROOT)
        if (value.length != 32) return null
        var buffer = 0
        var bits = 0
        val bytes = ArrayList<Byte>(20)
        for (char in value.uppercase(java.util.Locale.ROOT)) {
            val digit = base32.indexOf(char)
            if (digit < 0) return null
            buffer = (buffer shl 5) or digit
            bits += 5
            if (bits >= 8) {
                bits -= 8
                bytes.add((buffer shr bits).toByte())
            }
        }
        return bytes.joinToString("") { "%02x".format(it.toInt() and 255) }
    }
}
