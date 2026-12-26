package org.popcorntime.desktop

import org.junit.Assert.*
import org.junit.Test
import org.popcorntime.shared.Download
import org.popcorntime.shared.DownloadPhase
import java.nio.file.Files

class AppStoreTest {
    @Test fun restoresPositionsAndPausesInterruptedDownloads() {
        val root = Files.createTempDirectory("popcorn-store-test")
        try {
            val store = AppStore(root)
            store.savePosition("tt123", 12345)
            store.configure("https://example.org/", "https://example.org/streams/")
            store.saveDownloads(listOf(Download("abc", "Film", "magnet:?xt=test", 3, DownloadPhase.DOWNLOADING, .5f)))
            val restored = AppStore(root)
            assertEquals(12345L, restored.position("tt123"))
            assertEquals("https://example.org/", restored.setting("catalog", ""))
            assertEquals(DownloadPhase.PAUSED, restored.downloads().single().phase)
            assertEquals(3, restored.downloads().single().fileIndex)
        } finally {
            root.toFile().deleteRecursively()
        }
    }
}
