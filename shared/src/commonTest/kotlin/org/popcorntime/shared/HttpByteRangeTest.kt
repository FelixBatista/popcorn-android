package org.popcorntime.shared

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class HttpByteRangeTest {
    @Test fun parsesClosedOpenAndSuffixRanges() {
        assertEquals(HttpByteRange(2, 5), HttpByteRange.parse("bytes=2-5", 10))
        assertEquals(HttpByteRange(2, 9), HttpByteRange.parse("bytes=2-", 10))
        assertEquals(HttpByteRange(7, 9), HttpByteRange.parse("bytes=-3", 10))
        assertEquals(HttpByteRange(0, 9), HttpByteRange.parse("bytes=-99", 10))
        assertEquals(HttpByteRange(2, 9), HttpByteRange.parse("bytes=2-999", 10))
        assertEquals(4L, HttpByteRange.parse("bytes=2-5", 10)?.length)
    }

    @Test fun rejectsInvalidAndUnsatisfiableRanges() {
        for (header in listOf("bytes=-", "bytes=-0", "bytes=10-", "bytes=4-2",
            "bytes=0-1,4-5", "bytes=abc-", "bytes=999999999999999999999-")) {
            assertNull(HttpByteRange.parse(header, 10), header)
        }
        assertNull(HttpByteRange.parse("bytes=0-", 0))
    }
}
