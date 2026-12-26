// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.content

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DecodedPreferenceCacheTest {
    @Test fun cachesByCiphertextAndObservesChangedValues() {
        val cache = DecodedPreferenceCache(capacity = 2)
        var decodes = 0
        fun read(encoded: String) = cache.getOrDecode(encoded) { decodes++; "decoded $it" }

        assertEquals("decoded first", read("first"))
        assertEquals("decoded first", read("first"))
        assertEquals("decoded second", read("second"))
        assertEquals(2, decodes)
        read("first")
        read("third")
        read("second")
        assertEquals(4, decodes)
    }

    @Test fun cachesInvalidValuesAndDoesNotRetainLargeValues() {
        val cache = DecodedPreferenceCache(capacity = 2, maxEncodedLength = 3)
        var decodes = 0
        fun read(encoded: String) = cache.getOrDecode(encoded) { decodes++; null }

        assertNull(read("bad"))
        assertNull(read("bad"))
        assertEquals(1, decodes)
        read("large")
        read("large")
        assertEquals(3, decodes)
    }
}
