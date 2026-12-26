// SPDX-License-Identifier: GPL-3.0-or-later
package org.popcorntime.shared

import kotlin.test.*

class BufferPolicyTest {
    @Test fun unknownBitrateUsesBytesAndStallsEscalate() {
        val p = AdaptiveBufferPolicy()
        assertNull(p.targetSeconds(0, null))
        assertEquals(123, p.targetBytes(0, null, 123))
        assertEquals(15, p.targetSeconds(0, 1000))
        p.stall(1000); p.stall(2000)
        assertEquals(30, p.targetSeconds(2000, 1000))
        assertEquals(15, p.targetSeconds(62001, 1000))
    }
    @Test fun steadyVerifiedRateUsesFiveSeconds() {
        val p = AdaptiveBufferPolicy()
        for (i in 0..10) p.verified(i * 1000L, i * 4000L)
        assertEquals(5, p.targetSeconds(10000, 1000))
        p.verified(11000, 40000)
        assertEquals(15, p.targetSeconds(11000, 1000))
    }
    @Test fun diskReserveIsInclusive() {
        assertFalse(StorageReserve.canWrite(StorageReserve.MIN_FREE_BYTES - 1))
        assertTrue(StorageReserve.canWrite(StorageReserve.MIN_FREE_BYTES))
    }

    @Test fun adaptiveTargetsBecomeBoundedWholePieceWindows() {
        val p = AdaptiveBufferPolicy()
        val rate = 100_000L
        val piece = 256 * 1024
        for (i in 0..10) p.verified(i * 1000L, i * 400_000L)
        assertEquals(2, TorrentPieceBudget.count(p.targetBytes(10_000, rate, 0), piece, 2, 20))
        assertEquals(4, TorrentPieceBudget.count(p.targetBytes(10_000, rate, 0), piece, 4, 24))
        p.verified(11_000, 4_000_000L)
        assertEquals(6, TorrentPieceBudget.count(p.targetBytes(11_000, rate, 0), piece, 4, 24))
        p.stall(11_000); p.stall(12_000)
        assertEquals(12, TorrentPieceBudget.count(p.targetBytes(12_000, rate, 0), piece, 4, 24))
        assertEquals(24, TorrentPieceBudget.count(Long.MAX_VALUE, 1, 4, 24))
        assertEquals(5, TorrentPieceBudget.count(1025, 256, 2, 20))
    }
}
