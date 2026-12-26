// SPDX-License-Identifier: GPL-3.0-or-later
package org.popcorntime.android.tv

import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import butter.droid.base.providers.media.models.Movie
import butter.droid.base.torrent.StreamInfo
import butter.droid.base.utils.LibraryStore
import org.junit.Assert.*
import org.junit.Assume.assumeFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.popcorntime.shared.WatchNextPolicy
import java.util.UUID

/** Exercises the TV app's real library database without changing launcher settings. */
@RunWith(AndroidJUnit4::class)
class WatchNextLibraryTest {
    @Test fun progressIsProfileScopedAndCompletionRemovesTheProgram() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val original = LibraryStore.activeProfile(context)
        // Switching away from a child requires a guardian PIN.
        assumeFalse("Run with an adult profile active", original.child)
        val created = mutableListOf<String>()
        val unique = UUID.randomUUID().toString()
        try {
            val first = requireNotNull(LibraryStore.createProfile(context, "Watch Next A $unique", false, null, null))
            created.add(first.id)
            val second = requireNotNull(LibraryStore.createProfile(context, "Watch Next B $unique", false, null, null))
            created.add(second.id)
            assertTrue(LibraryStore.switchProfile(context, first.id))
            val movie = Movie().apply { videoId = "test-$unique"; title = "Watch Next test" }
            val info = StreamInfo(movie, "magnet:?xt=synthetic", null, "720p")
            val token = LibraryStore.beginSession(context, info)
            assertTrue(token.isNotEmpty())
            LibraryStore.saveProgress(context, info, token, 60_000, 1_800_000)
            val entry = LibraryStore.entries(context).single { it.record.key == LibraryStore.key(info) }
            assertEquals(token, entry.sessionId)
            val candidate = WatchNextPolicy.Candidate(
                first.id + entry.record.key.storageId, entry.record.key, token,
                entry.record.positionMs, entry.record.durationMs, entry.watchedAt,
                entry.record.completed, entry.record.continueWatching,
            )
            val published = WatchNextPolicy.plan(true, listOf(candidate), emptyList(), emptyMap())!!
            assertEquals(1, published.upserts.size)
            val remembered = mapOf(candidate.id to WatchNextPolicy.Remembered(token, entry.watchedAt))
            val removed = WatchNextPolicy.plan(true, listOf(candidate), emptyList(), remembered)!!
            assertTrue(removed.upserts.isEmpty())
            assertTrue(removed.retained.getValue(candidate.id).dismissed)

            assertTrue(LibraryStore.switchProfile(context, second.id))
            assertTrue(LibraryStore.entries(context).none { it.record.key == entry.record.key })
            LibraryStore.saveProgress(context, info, token, 90_000, 1_800_000)
            assertTrue(LibraryStore.entries(context).none { it.record.key == entry.record.key })
            assertTrue(LibraryStore.switchProfile(context, first.id))
            val restarted = LibraryStore.beginSession(context, info)
            assertNotEquals(token, restarted)
            LibraryStore.saveProgress(context, info, restarted, 90_000, 1_800_000)
            LibraryStore.complete(context, info, restarted)
            val complete = LibraryStore.entries(context).single { it.record.key == entry.record.key }
            assertTrue(complete.record.completed)
            assertFalse(complete.record.continueWatching)
            val removeCompleted = WatchNextPolicy.plan(
                true, listOf(candidate.copy(completed = complete.record.completed)),
                listOf(WatchNextPolicy.Row(candidate.id, 42, true)), remembered,
            )!!
            assertEquals(listOf(42L), removeCompleted.deletes)
        } finally {
            if (LibraryStore.activeProfileId(context) != original.id) {
                assertTrue(LibraryStore.switchProfile(context, original.id))
            }
            // Only remove the profiles created by this test, leaving PIN and user data unchanged.
            if (created.isNotEmpty()) {
                SQLiteDatabase.openDatabase(context.getDatabasePath("streaming-library.db").path, null,
                    SQLiteDatabase.OPEN_READWRITE).use { db ->
                    db.beginTransaction()
                    try {
                        for (id in created) {
                            for (table in listOf("entries", "collections", "members")) {
                                db.delete(table, "profile=?", arrayOf(id))
                            }
                            db.delete("profiles", "id=?", arrayOf(id))
                        }
                        db.setTransactionSuccessful()
                    } finally { db.endTransaction() }
                }
            }
        }
    }
}
