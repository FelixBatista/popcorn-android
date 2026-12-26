// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.manager.updater

import android.content.Context
import android.util.Log
import butter.droid.base.R
import butter.droid.base.content.preferences.Prefs
import butter.droid.base.utils.PrefUtils
import com.fasterxml.jackson.databind.ObjectMapper
import com.github.se_bastiaan.torrentstream.TorrentStream
import com.github.se_bastiaan.torrentstream.exceptions.NotInitializedException
import org.libtorrent4j.Hex
import org.libtorrent4j.SessionManager
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/** Refreshes signed DHT settings off the main thread when a torrent session is available. */
@Singleton
class DhtManager @Inject constructor(
    private val context: Context, private val mapper: ObjectMapper,
) : Runnable {
    private val executor = Executors.newSingleThreadScheduledExecutor()
    private val updating = AtomicBoolean(false)

    fun updateSettings() {
        val updated = PrefUtils.get(context, Prefs.DHT_UPDATED, 0L)
        if (updated + UPDATE_INTERVAL > System.currentTimeMillis() / 1000) return
        if (updating.compareAndSet(false, true)) executor.execute(this)
    }

    override fun run() {
        var retry = false
        try {
            updateFromDHT(TorrentStream.getInstance().getSessionManager() ?: throw NotInitializedException())
        } catch (_: NotInitializedException) {
            retry = true
            Log.d(TAG, "Torrent session not initialized; retrying DHT update")
            executor.schedule(this, 5, TimeUnit.SECONDS)
        } catch (error: RuntimeException) {
            Log.e(TAG, "Unable to update settings from DHT", error)
        } finally {
            if (!retry) updating.set(false)
        }
    }

    private fun updateFromDHT(session: SessionManager) {
        val key = context.getString(R.string.dht_public_key)
        val data = session.dhtGetItem(Hex.decode(key), Hex.decode(""), 20) ?: return
        if (data.seq <= PrefUtils.get(context, Prefs.DHT_SEQ, 0L)) return
        val content = data.item.string()
        if (content.length > MAX_SETTINGS_BYTES) return
        PrefUtils.save(context, Prefs.DHT_DATA, content)
        PrefUtils.save(context, Prefs.DHT_SEQ, data.seq)
        PrefUtils.save(context, Prefs.DHT_UPDATED, System.currentTimeMillis() / 1000)
    }

    fun servers(): Array<String> {
        val json = PrefUtils.get(context, Prefs.DHT_DATA, "")
        if (json.isEmpty() || json.length > MAX_SETTINGS_BYTES) return emptyArray()
        return try {
            mapper.readValue(json, DhtObject::class.java)?.getServers() ?: emptyArray()
        } catch (_: IOException) {
            emptyArray()
        }
    }

    companion object {
        private const val TAG = "DHT"
        private const val UPDATE_INTERVAL = 7L * 24 * 60 * 60
        private const val MAX_SETTINGS_BYTES = 1024 * 1024
    }
}
