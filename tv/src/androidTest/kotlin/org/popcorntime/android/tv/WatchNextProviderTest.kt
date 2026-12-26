// SPDX-License-Identifier: GPL-3.0-or-later
package org.popcorntime.android.tv

import android.media.tv.TvContract
import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import butter.droid.base.providers.media.models.Movie
import butter.droid.base.torrent.StreamInfo
import butter.droid.base.utils.LibraryStore
import butter.droid.base.utils.WatchNextSupport
import butter.droid.tv.service.WatchNextPublisher
import org.junit.Assert.*
import org.junit.Assume.assumeFalse
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Exercises the platform provider when it is available on the test device. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 26)
class WatchNextProviderTest {
    @Test fun publishesUpdatesAndRemovesAnOptedInTitle() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assumeFalse(LibraryStore.activeProfile(context).child)
        assumeTrue("Watch Next provider unavailable", WatchNextSupport.available(context))
        val enabled = LibraryStore.watchNextEnabled(context)
        val id = "watch-next-test-${UUID.randomUUID()}"
        val info = StreamInfo(Movie().apply { videoId = id; title = id }, "magnet:?xt=synthetic", null, "720p")
        fun sync() {
            val done = CountDownLatch(1)
            WatchNextPublisher.sync(context) { done.countDown() }
            assertTrue("Watch Next sync timed out", done.await(15, TimeUnit.SECONDS))
        }
        fun positions(): List<Long> = context.contentResolver.query(
            TvContract.WatchNextPrograms.CONTENT_URI,
            arrayOf(TvContract.WatchNextPrograms.COLUMN_TITLE, TvContract.WatchNextPrograms.COLUMN_LAST_PLAYBACK_POSITION_MILLIS),
            null, null, null,
        )!!.use { cursor -> buildList { while (cursor.moveToNext()) if (cursor.getString(0) == id) add(cursor.getLong(1)) } }
        try {
            val session = LibraryStore.beginSession(context, info)
            LibraryStore.saveProgress(context, info, session, 180_000, 1_800_000)
            LibraryStore.setWatchNextEnabled(context, true)
            sync()
            assertEquals(listOf(180_000L), positions())
            LibraryStore.saveProgress(context, info, session, 240_000, 1_800_000)
            sync()
            assertEquals(listOf(240_000L), positions())
            LibraryStore.removeFromContinue(context, info)
            sync()
            assertTrue(positions().isEmpty())
        } finally {
            LibraryStore.deleteRecord(context, info)
            LibraryStore.setWatchNextEnabled(context, enabled)
            sync()
        }
    }

    @Test fun launcherDismissalDeletesRowUntilANewViewingSession() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assumeFalse(LibraryStore.activeProfile(context).child)
        assumeTrue("Watch Next provider unavailable", WatchNextSupport.available(context))
        val enabled = LibraryStore.watchNextEnabled(context)
        val uniqueTitle = "watch-next-dismiss-${UUID.randomUUID()}"
        val info = StreamInfo(Movie().apply { videoId = uniqueTitle; title = uniqueTitle }, "magnet:?xt=synthetic", null, "720p")
        fun awaitWorker(operation: ((() -> Unit) -> Unit)) {
            val done = CountDownLatch(1)
            operation { done.countDown() }
            assertTrue("Watch Next operation timed out", done.await(15, TimeUnit.SECONDS))
        }
        fun sync() = awaitWorker { done -> WatchNextPublisher.sync(context, done) }
        fun rowIds(): List<Long> = context.contentResolver.query(
            TvContract.WatchNextPrograms.CONTENT_URI,
            arrayOf("_id", TvContract.WatchNextPrograms.COLUMN_TITLE), null, null, null,
        )!!.use { cursor ->
            buildList { while (cursor.moveToNext()) if (cursor.getString(1) == uniqueTitle) add(cursor.getLong(0)) }
        }
        try {
            val session = LibraryStore.beginSession(context, info)
            LibraryStore.saveProgress(context, info, session, 180_000, 1_800_000)
            LibraryStore.setWatchNextEnabled(context, true)
            sync()
            val rowId = rowIds().single()
            // Simulate the launcher signal while the provider still exposes the row.
            awaitWorker { done -> WatchNextPublisher.onProgramDismissed(context, rowId, done) }
            assertTrue(rowIds().isEmpty())
            LibraryStore.saveProgress(context, info, session, 240_000, 1_800_000)
            sync()
            assertTrue(rowIds().isEmpty())
            val nextSession = LibraryStore.beginSession(context, info)
            LibraryStore.saveProgress(context, info, nextSession, 300_000, 1_800_000)
            sync()
            assertEquals(1, rowIds().size)
        } finally {
            LibraryStore.deleteRecord(context, info)
            LibraryStore.setWatchNextEnabled(context, enabled)
            sync()
        }
    }

    @Test fun switchingProfilesRemovesProgramsAndPreservesLauncherDismissal() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val original = LibraryStore.activeProfile(context)
        assumeFalse(original.child)
        assumeTrue("Watch Next provider unavailable", WatchNextSupport.available(context))
        val enabled = LibraryStore.watchNextEnabled(context)
        val created = mutableListOf<String>()
        val unique = UUID.randomUUID().toString()
        fun sync() {
            val done = CountDownLatch(1)
            WatchNextPublisher.sync(context) { done.countDown() }
            assertTrue("Watch Next sync timed out", done.await(15, TimeUnit.SECONDS))
        }
        fun rows(): Map<String, Long> = context.contentResolver.query(
            TvContract.WatchNextPrograms.CONTENT_URI,
            arrayOf(TvContract.WatchNextPrograms.COLUMN_TITLE, "_id"), null, null, null,
        )!!.use { cursor ->
            buildMap { while (cursor.moveToNext()) put(cursor.getString(0), cursor.getLong(1)) }
        }
        fun play(uniqueTitle: String) {
            val info = StreamInfo(Movie().apply { videoId = uniqueTitle; title = uniqueTitle }, "magnet:?xt=synthetic", null, "720p")
            val session = LibraryStore.beginSession(context, info)
            assertTrue(session.isNotEmpty())
            LibraryStore.saveProgress(context, info, session, 180_000, 1_800_000)
        }
        val firstTitle = "watch-next-first-$unique"
        val secondTitle = "watch-next-second-$unique"
        try {
            val first = requireNotNull(LibraryStore.createProfile(context, "Watch Next A $unique", false, null, null))
            created.add(first.id)
            val second = requireNotNull(LibraryStore.createProfile(context, "Watch Next B $unique", false, null, null))
            created.add(second.id)
            LibraryStore.setWatchNextEnabled(context, true)
            assertTrue(LibraryStore.switchProfile(context, first.id))
            play(firstTitle)
            sync()
            val firstRow = requireNotNull(rows()[firstTitle])
            val dismissed = CountDownLatch(1)
            WatchNextPublisher.onProgramDismissed(context, firstRow) { dismissed.countDown() }
            assertTrue(dismissed.await(15, TimeUnit.SECONDS))
            assertTrue(LibraryStore.switchProfile(context, second.id))
            play(secondTitle)
            sync()
            assertFalse(firstTitle in rows())
            assertTrue(secondTitle in rows())
            assertTrue(LibraryStore.switchProfile(context, first.id))
            sync()
            assertFalse(firstTitle in rows())
            assertFalse(secondTitle in rows())
        } finally {
            if (LibraryStore.activeProfileId(context) != original.id) {
                assertTrue(LibraryStore.switchProfile(context, original.id))
            }
            LibraryStore.setWatchNextEnabled(context, enabled)
            sync()
            if (created.isNotEmpty()) {
                SQLiteDatabase.openDatabase(context.getDatabasePath("streaming-library.db").path, null,
                    SQLiteDatabase.OPEN_READWRITE).use { db ->
                    db.beginTransaction()
                    try {
                        for (id in created) {
                            for (table in listOf("entries", "collections", "members")) db.delete(table, "profile=?", arrayOf(id))
                            db.delete("profiles", "id=?", arrayOf(id))
                        }
                        db.setTransactionSuccessful()
                    } finally { db.endTransaction() }
                }
            }
        }
    }
}
