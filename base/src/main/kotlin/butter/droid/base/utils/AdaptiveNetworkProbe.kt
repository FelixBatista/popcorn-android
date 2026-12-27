// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.utils

import android.content.Context
import android.net.ConnectivityManager
import android.os.Build
import android.os.PowerManager
import butter.droid.base.content.preferences.Prefs
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit
import kotlin.math.max

/** A short, bounded download. Network link speed alone does not measure internet throughput. */
object AdaptiveNetworkProbe {
    private val client = OkHttpClient.Builder().callTimeout(1450, TimeUnit.MILLISECONDS)
        .cache(null).build()
    private data class Sample(val network: Any, val kbps: Long, val at: Long, val windows: List<Long>)
    @Volatile private var sample: Sample? = null
    @Volatile private var running = false
    private var lastAttemptNetwork: Any? = null
    private var retryAfter = 0L
    private var consecutiveFailures = 0
    private fun now() = android.os.SystemClock.elapsedRealtime()

    private fun network(context: Context): Any? {
        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return null
        if (manager.isActiveNetworkMetered) return null
        val power = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        if (Build.VERSION.SDK_INT >= 21 && power?.isPowerSaveMode == true) return null
        return if (Build.VERSION.SDK_INT >= 23) manager.activeNetwork
        else @Suppress("DEPRECATION") manager.activeNetworkInfo?.takeIf { it.isConnected }?.type
    }

    fun bandwidth(context: Context): Long? {
        val current = runCatching { network(context) }.getOrNull() ?: return null
        return sample?.takeIf { it.network == current && now() - it.at < 15 * 60 * 1000L }?.kbps
    }

    fun samples(context: Context): List<Long> {
        val current = runCatching { network(context) }.getOrNull() ?: return emptyList()
        return sample?.takeIf { it.network == current && now() - it.at < 15 * 60 * 1000L }?.windows.orEmpty()
    }

    /** Runs off the UI thread, at most four 256 KiB requests and 1.5 seconds per cycle. */
    @Synchronized fun start(context: Context, force: Boolean = false) {
        val app = context.applicationContext
        if (!PrefUtils.get(app, Prefs.ADAPTIVE_TEST_ENABLED, true) || running) return
        val current = runCatching { network(app) }.getOrNull() ?: return
        if (!force && bandwidth(app) != null) return
        if (!force && current == lastAttemptNetwork && now() < retryAfter) return
        if (current != lastAttemptNetwork) consecutiveFailures = 0
        lastAttemptNetwork = current
        running = true
        Thread({
            val rates = mutableListOf<Long>()
            val deadline = now() + 1500
            try {
                repeat(4) {
                    if (now() >= deadline || network(app) != current) return@repeat
                    val remaining = max(1L, deadline - now())
                    val request = Request.Builder().url("https://speed.cloudflare.com/__down?bytes=262144")
                        .header("Cache-Control", "no-cache, no-store").header("Accept-Encoding", "identity").build()
                    val call = client.newCall(request)
                    call.timeout().timeout(remaining, TimeUnit.MILLISECONDS)
                    call.execute().use { response ->
                        if (!response.isSuccessful) return@use
                        val body = response.body ?: return@use
                        val input = body.byteStream()
                        val buffer = ByteArray(16384)
                        var bytes = 0L
                        val start = System.nanoTime()
                        while (bytes < 262144 && now() < deadline) {
                            val count = input.read(buffer, 0, minOf(buffer.size, (262144 - bytes).toInt()))
                            if (count < 0) break
                            bytes += count
                        }
                        val elapsed = System.nanoTime() - start
                        if (bytes >= 65536 && elapsed > 0) rates.add((bytes * 8_000_000.0 / elapsed).toLong())
                    }
                }
            } catch (_: Exception) {
                // Keep a previous compatible sample when the endpoint is unavailable.
            } finally {
                val sorted = rates.sorted()
                val measured = sorted.size >= 2 && runCatching { network(app) }.getOrNull() == current
                if (measured) {
                    val middle = sorted.size / 2
                    val median = if (sorted.size % 2 == 0) (sorted[middle - 1] + sorted[middle]) / 2 else sorted[middle]
                    if (median > 0) sample = Sample(current, median, now(), rates.toList())
                }
                synchronized(this) {
                    // Retry briefly when the network is still coming online, then back off.
                    consecutiveFailures = if (measured) 0 else (consecutiveFailures + 1).coerceAtMost(5)
                    val delay = if (measured) 60_000L else minOf(60_000L, 5_000L shl (consecutiveFailures - 1))
                    retryAfter = now() + delay
                    running = false
                }
            }
        }, "adaptive-network-probe").apply { isDaemon = true }.start()
    }
}
