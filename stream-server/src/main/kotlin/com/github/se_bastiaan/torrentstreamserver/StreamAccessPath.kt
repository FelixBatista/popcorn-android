// SPDX-License-Identifier: GPL-3.0-or-later
package com.github.se_bastiaan.torrentstreamserver

import java.security.MessageDigest
import java.security.SecureRandom

/** Unpredictable bearer paths scoped to one streaming server instance. */
class StreamAccessPath {
    private val token = ByteArray(32).also { SecureRandom().nextBytes(it) }
        .joinToString("") { "%02x".format(it.toInt() and 255) }

    fun path(file: String): String = "/$token/$file"

    fun matches(uri: String, file: String): Boolean {
        val parts = uri.split('/')
        return parts.size == 3 && parts[0].isEmpty() && parts[2] == file &&
            MessageDigest.isEqual(token.toByteArray(Charsets.US_ASCII), parts[1].toByteArray(Charsets.US_ASCII))
    }
}
