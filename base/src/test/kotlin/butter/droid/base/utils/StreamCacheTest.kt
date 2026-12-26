// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.utils

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class StreamCacheTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun cleanupPreservesUnmarkedAndActiveDirectories() {
        val root = temporary.newFolder("torrents")
        val user = File(root, "session-user").apply { mkdir(); File(this, "video.mp4").writeText("user") }
        val active = StreamCache.acquire(root)
        File(active, "stream.mp4").writeText("temporary")
        StreamCache.reclaim(root, onlyIfLow = false)
        Thread.sleep(150)
        assertTrue(user.isDirectory)
        assertTrue(active.isDirectory)
        StreamCache.release(active, remove = true)
        val deadline = System.currentTimeMillis() + 3000
        while (active.exists() && System.currentTimeMillis() < deadline) Thread.sleep(20)
        assertFalse(active.exists())
        assertTrue(user.isDirectory)
    }

    @Test fun retainedCacheCanBeReclaimedAfterRelease() {
        val root = temporary.newFolder("cache")
        val directory = StreamCache.acquire(root)
        StreamCache.release(directory, remove = false)
        assertTrue(directory.isDirectory)
        StreamCache.reclaim(root, onlyIfLow = false)
        val deadline = System.currentTimeMillis() + 3000
        while (directory.exists() && System.currentTimeMillis() < deadline) Thread.sleep(20)
        assertFalse(directory.exists())
    }

    @Test fun retainedSessionIsReusedWithoutSharingActiveDirectories() {
        val root = temporary.newFolder("reuse")
        val first = StreamCache.acquire(root, "torrent")
        val concurrent = StreamCache.acquire(root, "torrent")
        assertNotEquals(first, concurrent)
        StreamCache.release(first, remove = false)
        val reopened = StreamCache.acquire(root, "torrent")
        assertEquals(first, reopened)
        StreamCache.release(reopened, remove = true)
        StreamCache.release(concurrent, remove = true)
    }
}
