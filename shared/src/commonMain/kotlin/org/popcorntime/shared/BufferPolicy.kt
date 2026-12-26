// SPDX-License-Identifier: GPL-3.0-or-later
package org.popcorntime.shared

/** Disk reserve targets are independent of the decoder's memory allocation. */
class AdaptiveBufferPolicy {
    private val rates = mutableListOf<Pair<Long, Long>>()
    private val stalls = mutableListOf<Long>()

    fun verified(nowMs: Long, bytes: Long) {
        if (rates.lastOrNull()?.first == nowMs) rates.removeAt(rates.lastIndex)
        rates.add(nowMs to bytes.coerceAtLeast(0))
        while (rates.size > 2 && rates[1].first <= nowMs - 10_000) rates.removeAt(0)
    }

    fun stall(nowMs: Long) {
        stalls.add(nowMs)
        stalls.removeAll { it < nowMs - 60_000 }
    }

    fun targetSeconds(nowMs: Long, bitrateBytesPerSecond: Long?): Int? {
        if (bitrateBytesPerSecond == null || bitrateBytesPerSecond <= 0) return null
        stalls.removeAll { it < nowMs - 60_000 }
        if (stalls.size >= 2) return 30
        val samples = rates.filter { it.first >= nowMs - 10_000 }
        if (samples.size < 3 || samples.last().first - samples.first().first < 5_000) return 15
        val ratesPerSecond = samples.zipWithNext().mapNotNull { (a, b) ->
            val elapsed = b.first - a.first
            if (elapsed <= 0 || b.second < a.second) null else (b.second - a.second) * 1000.0 / elapsed
        }
        if (ratesPerSecond.isEmpty()) return 15
        val average = ratesPerSecond.average()
        val unstable = average < bitrateBytesPerSecond * 1.25 ||
            ratesPerSecond.any { kotlin.math.abs(it - average) > average * 0.5 }
        return if (unstable) 15 else 5
    }

    fun targetBytes(nowMs: Long, bitrateBytesPerSecond: Long?, byteFallback: Long): Long {
        val seconds = targetSeconds(nowMs, bitrateBytesPerSecond) ?: return byteFallback.coerceAtLeast(0)
        val rate = bitrateBytesPerSecond!!
        return if (rate > Long.MAX_VALUE / seconds) Long.MAX_VALUE else rate * seconds
    }
}

/** Convert a byte budget to whole pieces without overflowing on large files. */
object TorrentPieceBudget {
    fun count(bytes: Long, pieceLength: Int, minimum: Int, maximum: Int): Int {
        require(pieceLength > 0 && minimum > 0 && maximum >= minimum)
        val size = bytes.coerceAtLeast(0)
        val pieces = size / pieceLength + if (size % pieceLength == 0L) 0 else 1
        return pieces.coerceIn(minimum.toLong(), maximum.toLong()).toInt()
    }
}

object StorageReserve {
    const val MIN_FREE_BYTES = 256L * 1024 * 1024
    fun canWrite(available: Long) = available >= MIN_FREE_BYTES
}
