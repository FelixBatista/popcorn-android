package org.popcorntime.shared

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class LibraryPolicyTest {
    @Test fun keysDistinguishProvidersEpisodesAndEditions() {
        val key = LibraryKey("catalog", LibraryKind.EPISODE, "series", "episode")
        assertEquals(key.storageId, key.copy().storageId)
        assertNotEquals(key.storageId, key.copy(provider = "other").storageId)
        assertNotEquals(key.storageId, key.copy(episodeId = "other").storageId)
        assertNotEquals(key.storageId, key.copy(editionId = "extended").storageId)
        assertNotEquals(
            LibraryKey("ab", LibraryKind.MOVIE, "c").storageId,
            LibraryKey("a", LibraryKind.MOVIE, "bc").storageId,
        )
    }

    @Test fun childRequiresKnownAllowedCertification() {
        val child = LibraryProfile("child", "Child", true, 12)
        assertTrue(ProfilePolicy.allows(child, 10))
        assertTrue(ProfilePolicy.allows(child, 12))
        assertFalse(ProfilePolicy.allows(child, 14))
        assertFalse(ProfilePolicy.allows(child, null))
        assertTrue(ProfilePolicy.allows(LibraryProfile("adult", "Adult"), null))
    }
}
