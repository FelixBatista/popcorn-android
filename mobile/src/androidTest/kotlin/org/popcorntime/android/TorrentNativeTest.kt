package org.popcorntime.android

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.libtorrent4j.SessionManager
import org.libtorrent4j.TorrentInfo

@RunWith(AndroidJUnit4::class)
class TorrentNativeTest {
    @Test fun opensMetadataAndStartsSession() {
        val metadata = ByteArrayOutputStream().apply {
            write("d4:infod6:lengthi1e4:name9:video.mp412:piece lengthi16384e6:pieces20:".toByteArray(Charsets.US_ASCII))
            write(MessageDigest.getInstance("SHA-1").digest(byteArrayOf(1)))
            write("ee".toByteArray(Charsets.US_ASCII))
        }
        val info = TorrentInfo(metadata.toByteArray())
        assertEquals(1L, info.totalSize())
        assertEquals(1, info.numFiles())
        val session = SessionManager()
        try {
            session.start()
            assertTrue(session.isRunning)
            assertNotNull(info.infoHash())
        } finally { session.stop() }
    }
}
