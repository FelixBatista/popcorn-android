// SPDX-License-Identifier: GPL-3.0-or-later
package org.popcorntime.shared

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class StartupBufferPolicyTest {
    private val kib = 1024
    private val mib = 1024L * kib

    @Test fun startupDoesNotWaitForTheFullPlaybackReserve() {
        assertEquals(8, StartupBufferPolicy.pieceCount(20 * mib, 4_000 * mib, 256 * kib, 0))
        assertEquals(2, StartupBufferPolicy.pieceCount(20 * mib, 4_000 * mib, 1024 * kib, 0))
        assertEquals(1, StartupBufferPolicy.pieceCount(null, 4_000 * mib, 4 * kib * kib, 0))
        assertEquals(8, StartupBufferPolicy.pieceCount(Long.MAX_VALUE, Long.MAX_VALUE, 1, Long.MAX_VALUE))
    }

    @Test fun accountsForFileBoundariesAndExplicitSmallTargets() {
        assertEquals(3, StartupBufferPolicy.pieceCount(null, 10 * mib, 1024 * kib, 1))
        assertEquals(2, StartupBufferPolicy.pieceCount(null, 10, 1024, 1020))
        assertEquals(1, StartupBufferPolicy.pieceCount(1, 10 * mib, 1024, 1023))
        assertEquals(1, StartupBufferPolicy.pieceCount(0, 10 * mib, 1024, 0))
    }

    @Test fun rejectsInvalidMetadata() {
        assertFailsWith<IllegalArgumentException> { StartupBufferPolicy.pieceCount(null, 0, 1024, 0) }
        assertFailsWith<IllegalArgumentException> { StartupBufferPolicy.pieceCount(null, 1, 0, 0) }
        assertFailsWith<IllegalArgumentException> { StartupBufferPolicy.pieceCount(null, 1, 1024, -1) }
    }
}
