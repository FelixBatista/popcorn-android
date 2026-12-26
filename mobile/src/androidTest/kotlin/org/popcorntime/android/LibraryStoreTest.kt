package org.popcorntime.android

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import butter.droid.base.providers.media.models.Movie
import butter.droid.base.torrent.StreamInfo
import butter.droid.base.utils.LibraryStore
import java.util.UUID
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LibraryStoreTest {
    @Test fun clearingHistoryPreservesProgressAndCompletionAcrossSync() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        fun movie() = StreamInfo(Movie().apply {
            videoId = "history-test-${UUID.randomUUID()}"; title = videoId
        }, "magnet:?xt=synthetic", null, "720p")
        val progress = movie()
        val completed = movie()
        val profile = LibraryStore.activeProfileId(context)
        try {
            val first = LibraryStore.beginSession(context, progress)
            LibraryStore.saveProgress(context, progress, first, 12000, 60000)
            LibraryStore.complete(context, completed, LibraryStore.beginSession(context, completed))
            val before = LibraryStore.exportRecords(context, profile).associateBy { it.key }
            LibraryStore.clearHistory(context)
            val after = LibraryStore.exportRecords(context, profile).associateBy { it.key }
            val p = after.getValue(LibraryStore.key(progress))
            val c = after.getValue(LibraryStore.key(completed))
            assertEquals(12000L, p.positionMs)
            assertTrue(p.continueWatching)
            assertTrue(c.completed)
            assertEquals(0L, p.watchedAt)
            assertEquals(0L, c.watchedAt)
            assertTrue(p.updatedAt > before.getValue(p.key).updatedAt)
            assertFalse(LibraryStore.applyRecord(context, profile, before.getValue(p.key)))
        } finally {
            LibraryStore.deleteRecord(context, progress)
            LibraryStore.deleteRecord(context, completed)
        }
    }

    @Test fun collectionChangesSynchronizeWithoutRestoringAnOlderMembership() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val id = "collection-test-${UUID.randomUUID()}"
        val info = StreamInfo(Movie().apply { videoId = id; title = id }, "magnet:?xt=synthetic", null, "720p")
        val profile = LibraryStore.activeProfileId(context)
        try {
            LibraryStore.setCollection(context, "Family", info, true)
            val added = LibraryStore.exportRecords(context, profile).single { it.key == LibraryStore.key(info) }
            assertEquals(setOf("Family"), added.collections)
            LibraryStore.setCollection(context, "Family", info, false)
            val removed = LibraryStore.exportRecords(context, profile).single { it.key == LibraryStore.key(info) }
            assertTrue(removed.collections.isEmpty())
            assertTrue(removed.updatedAt > added.updatedAt)
            assertFalse(LibraryStore.applyRecord(context, profile, added))
            assertTrue(LibraryStore.applyRecord(context, profile, added.copy(updatedAt = removed.updatedAt + 1)))
            assertTrue(LibraryStore.collections(context)["Family"]?.contains(added.key.storageId) == true)
        } finally { LibraryStore.deleteRecord(context, info) }
    }

    @Test fun importsLegacyPositionOnceAndCompletesTheOriginalSession() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val id = "legacy-test-${UUID.randomUUID()}"
        val hash = MessageDigest.getInstance("SHA-256").digest("media:$id".toByteArray())
            .joinToString("") { "%02x".format(it.toInt() and 255) }
        val legacy = context.getSharedPreferences("playback_resume_positions", 0)
        val info = StreamInfo(Movie().apply { videoId = id; title = "Legacy test" }, "magnet:?xt=synthetic", null, "720p")
        try {
            assertTrue(legacy.edit().putLong("position_$hash", 12000).commit())
            LibraryStore.setFlags(context, info, favorite = true)
            assertEquals(12000L, LibraryStore.position(context, info))
            val session = LibraryStore.beginSession(context, info)
            LibraryStore.saveProgress(context, info, session, 20000, 60000)
            assertEquals(20000L, LibraryStore.position(context, info))
            LibraryStore.clearCheckpoint(context, info, session)
            assertEquals(0L, LibraryStore.position(context, info))
            LibraryStore.complete(context, info, session)
            assertTrue(LibraryStore.record(context, info)?.completed == true)
            assertTrue(LibraryStore.record(context, info)?.favorite == true)
        } finally {
            legacy.edit().remove("position_$hash").commit()
            LibraryStore.deleteRecord(context, info)
        }
    }

    @Test fun checkpointsFlagsAndRemovalRejectStaleSessions() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val movie = Movie().apply {
            videoId = "library-test-${UUID.randomUUID()}"
            title = "Synthetic library title"
        }
        val info = StreamInfo(movie, "magnet:?xt=synthetic", null, "720p")
        try {
            val first = LibraryStore.beginSession(context, info)
            LibraryStore.saveProgress(context, info, first, 12000, 60000)
            assertEquals(12000L, LibraryStore.position(context, info))
            LibraryStore.setFlags(context, info, favorite = true, later = true)
            assertTrue(LibraryStore.record(context, info)?.favorite == true)
            LibraryStore.removeFromContinue(context, info)
            LibraryStore.saveProgress(context, info, first, 24000, 60000)
            assertEquals(12000L, LibraryStore.position(context, info))
            assertFalse(LibraryStore.record(context, info)?.continueWatching == true)
            val second = LibraryStore.beginSession(context, info)
            LibraryStore.complete(context, info, second)
            assertTrue(LibraryStore.record(context, info)?.completed == true)
            assertEquals(0L, LibraryStore.position(context, info))
        } finally {
            LibraryStore.deleteRecord(context, info)
        }
    }
}
