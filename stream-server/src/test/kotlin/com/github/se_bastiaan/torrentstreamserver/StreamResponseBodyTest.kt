// SPDX-License-Identifier: GPL-3.0-or-later
package com.github.se_bastiaan.torrentstreamserver

import com.github.se_bastiaan.torrentstreamserver.nanohttpd.NanoHTTPD
import java.io.ByteArrayInputStream
import org.junit.Assert.*
import org.junit.Test

class StreamResponseBodyTest {
    @Test fun headNeverOpensATorrentReader() {
        var opened = false
        val body = streamResponseBody(NanoHTTPD.Method.HEAD) {
            opened = true
            ByteArrayInputStream(byteArrayOf(1))
        }
        assertFalse(opened)
        assertEquals(-1, body.use { it.read() })
    }

    @Test fun getOpensTheReader() {
        val expected = ByteArrayInputStream(byteArrayOf(42))
        assertSame(expected, streamResponseBody(NanoHTTPD.Method.GET) { expected })
    }
}
