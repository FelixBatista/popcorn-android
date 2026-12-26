// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.utils

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class StreamCacheTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun existingDirectoryIsNeverMarkedOrCleared() {
        val directory = temporary.newFolder("torrents")
        val userFile = File(directory, "video.mp4").apply { writeText("user data") }
        StreamCache.prepare(directory)
        StreamCache.clearOwned(directory)
        assertTrue(userFile.isFile)
    }

    @Test fun newlyCreatedCacheCanBeCleared() {
        val directory = File(temporary.root, "torrents")
        StreamCache.prepare(directory)
        assertTrue(directory.isDirectory)
        File(directory, "stream.mp4").writeText("temporary data")
        StreamCache.clearOwned(directory)
        assertFalse(directory.exists())
    }
}
