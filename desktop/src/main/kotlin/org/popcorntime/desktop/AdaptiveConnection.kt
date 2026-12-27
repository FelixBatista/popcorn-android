// SPDX-License-Identifier: GPL-3.0-or-later
package org.popcorntime.desktop

import java.net.HttpURLConnection
import java.net.NetworkInterface
import java.net.URL
import java.util.Collections

/** Bounded internet throughput measurement. Network identity stays in memory. */
class AdaptiveConnection {
    private data class Sample(val network: String, val kbps: Long, val at: Long, val windows: List<Long>)
    @Volatile private var sample: Sample? = null
    private fun network(): String? = runCatching {
        Collections.list(NetworkInterface.getNetworkInterfaces()).filter { it.isUp && !it.isLoopback }
            .flatMap { item -> Collections.list(item.inetAddresses).filterNot { it.isLoopbackAddress }
                .map { item.name + "/" + it.hostAddress } }.sorted().joinToString("|").takeIf { it.isNotBlank() }
    }.getOrNull()

    /** Used only to invalidate the in-memory estimate when the active network changes. */
    fun networkKey(): String? = network()

    fun bandwidth(): Long? = sample?.takeIf {
        it.network == network() && System.nanoTime() - it.at < 15 * 60 * 1_000_000_000L
    }?.kbps

    fun samples(): List<Long> = sample?.takeIf {
        it.network == network() && System.nanoTime() - it.at < 15 * 60 * 1_000_000_000L
    }?.windows.orEmpty()

    /** Call on an IO thread. The total budget is 1 MiB and 1.5 seconds. */
    fun test(force: Boolean = false, onSample: (List<Long>) -> Unit = {}): Long? {
        val current = network() ?: return null
        if (!force) bandwidth()?.let { return it }
        val deadline = System.nanoTime() + 1_500_000_000L
        val rates = mutableListOf<Long>()
        repeat(4) {
            val remaining = ((deadline - System.nanoTime()) / 1_000_000).toInt()
            if (remaining <= 0 || network() != current) return@repeat
            val connection = URL("https://speed.cloudflare.com/__down?bytes=262144").openConnection() as HttpURLConnection
            try {
                connection.useCaches = false
                connection.setRequestProperty("Cache-Control", "no-cache, no-store")
                connection.setRequestProperty("Accept-Encoding", "identity")
                connection.connectTimeout = remaining
                connection.readTimeout = remaining
                connection.inputStream.use { input ->
                    val buffer = ByteArray(16384)
                    var bytes = 0
                    val start = System.nanoTime()
                    while (bytes < 262144 && System.nanoTime() < deadline) {
                        val count = input.read(buffer, 0, minOf(buffer.size, 262144 - bytes))
                        if (count < 0) break
                        bytes += count
                    }
                    val elapsed = System.nanoTime() - start
                    if (bytes >= 65536 && elapsed > 0) {
                        rates.add((bytes * 8_000_000.0 / elapsed).toLong())
                        onSample(rates.toList())
                    }
                }
            } catch (_: Exception) {
                // Incomplete windows cannot establish a reliable estimate.
            } finally { connection.disconnect() }
        }
        if (rates.size < 2 || network() != current) return bandwidth()
        val sorted = rates.sorted()
        val middle = sorted.size / 2
        val rate = if (sorted.size % 2 == 0) (sorted[middle - 1] + sorted[middle]) / 2 else sorted[middle]
        if (rate > 0) sample = Sample(current, rate, System.nanoTime(), rates.toList())
        return bandwidth()
    }
}
