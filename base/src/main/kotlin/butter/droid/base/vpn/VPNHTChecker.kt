// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.vpn

import android.content.Context
import butter.droid.base.utils.PackageUtils
import butter.droid.base.utils.PrefUtils
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class VPNHTChecker @Inject constructor(private val context: Context, private val client: OkHttpClient) {
    private val checking = AtomicBoolean(false)
    @Volatile private var lastAttempt = 0L

    fun isDownloadAvailable(): Boolean {
        if (PackageUtils.isInstalled(context, VPNManager.PACKAGE_VPNHT) || PrefUtils.get(context, AVAILABLE, false)) return true
        val now = android.os.SystemClock.elapsedRealtime()
        if ((lastAttempt == 0L || now - lastAttempt >= RETRY_INTERVAL) && checking.compareAndSet(false, true)) {
            lastAttempt = now
            val request = Request.Builder().head().url("https://play.google.com/store/apps/details?id=ht.vpn.android").build()
            client.newCall(request).enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) { checking.set(false) }
                override fun onResponse(call: Call, response: Response) {
                    response.use { if (it.isSuccessful) PrefUtils.save(context, AVAILABLE, true) }
                    checking.set(false)
                }
            })
        }
        return false
    }

    private companion object {
        const val AVAILABLE = "vpn_available"
        const val RETRY_INTERVAL = 5 * 60 * 1000L
    }
}
