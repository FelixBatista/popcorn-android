package org.popcorntime.shared

import kotlinx.serialization.json.*
import kotlin.test.*

class LibrarySyncTest {
    private val record = LibraryRecord(
        LibraryKey("cinemeta", LibraryKind.EPISODE, "series", "episode", "cut"),
        "Episode", 12, 1234, 60000, false, true, true, false, false, 100, setOf("Drama", "Family"), 90,
    )

    @Test fun recordsRoundTripAndRejectInvalidInput() {
        assertEquals(record, LibraryRecordCodec.decode(LibraryRecordCodec.encode(record)))
        assertNull(LibraryRecordCodec.decode(buildJsonObject { put("kind", "EPISODE") }))
        val invalid = JsonObject(LibraryRecordCodec.encode(record) + ("position" to JsonPrimitive(-1)))
        assertNull(LibraryRecordCodec.decode(invalid))
        val invalidCollections = JsonObject(LibraryRecordCodec.encode(record) +
            ("collections" to buildJsonArray { add(JsonPrimitive(7)) }))
        assertNull(LibraryRecordCodec.decode(invalidCollections))
        val encoded = LibraryRecordCodec.encode(record)
        assertNull(LibraryRecordCodec.decode(JsonObject(encoded + ("watchedAt" to JsonPrimitive(-1)))))
        assertEquals(100L, LibraryRecordCodec.decode(JsonObject(encoded - "watchedAt"))?.watchedAt)
    }

    @Test fun malformedOptionalIdentityNeverBecomesACanonicalKey() {
        val canonical = record.copy(key = LibraryKey("catalog:0", LibraryKind.MOVIE, "tt1234567"))
        val encoded = LibraryRecordCodec.encode(canonical)
        for (invalid in listOf(JsonPrimitive(""), JsonPrimitive(" "), JsonPrimitive("x".repeat(1025)),
            JsonNull, buildJsonObject { put("id", "cut") }, JsonPrimitive(123))) {
            assertNull(LibraryRecordCodec.decode(JsonObject(encoded + ("editionId" to invalid))))
            assertNull(LibraryRecordCodec.decode(JsonObject(encoded + ("episodeId" to invalid))))
        }
        assertEquals(canonical, LibraryRecordCodec.decode(encoded))
    }

    @Test fun conflictsConvergeAndDeletionWinsTies() {
        val changed = record.copy(favorite = false)
        assertNotEquals(LibrarySyncPolicy.accepts(record, changed), LibrarySyncPolicy.accepts(changed, record))
        val deleted = record.copy(deleted = true)
        assertTrue(LibrarySyncPolicy.accepts(record, deleted))
        assertFalse(LibrarySyncPolicy.accepts(deleted, record))
        assertFalse(LibrarySyncPolicy.accepts(record, record))
        assertTrue(LibrarySyncPolicy.accepts(record, record.copy(updatedAt = 101)))
        assertFalse(LibrarySyncPolicy.accepts(record, record.copy(updatedAt = 99)))
    }
}
