package butter.droid.base.utils

import android.content.Context
import android.net.ConnectivityManager
import butter.droid.base.ButterApplication
import java.net.Inet4Address

/** Network helpers compatible with Android 5 and with Wi-Fi and Ethernet TV boxes. */
@Suppress("DEPRECATION")
object NetworkUtils {
    private fun manager(context: Context) = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    private fun activeInfo(context: Context) = manager(context)?.activeNetworkInfo

    @JvmStatic fun isWifiConnected(context: Context) = activeInfo(context)?.let {
        it.isConnected && it.type == ConnectivityManager.TYPE_WIFI
    } ?: false

    @JvmStatic fun isEthernetConnected(context: Context) = activeInfo(context)?.let {
        it.isConnected && it.type == ConnectivityManager.TYPE_ETHERNET
    } ?: false

    @JvmStatic fun isNetworkConnected(context: Context) = activeInfo(context)?.isConnected == true

    @JvmStatic fun getLocalIPAddress(): String {
        val manager = manager(ButterApplication.getAppContext()) ?: return "127.0.0.1"
        val active = manager.activeNetworkInfo ?: return "127.0.0.1"
        if (!active.isConnected) return "127.0.0.1"
        for (network in manager.allNetworks) {
            val info = manager.getNetworkInfo(network) ?: continue
            if (!info.isConnected || info.type != active.type) continue
            val properties = manager.getLinkProperties(network) ?: continue
            for (link in properties.linkAddresses) {
                val address = link.address
                if (address is Inet4Address && !address.isLoopbackAddress) return address.hostAddress ?: "127.0.0.1"
            }
        }
        return "127.0.0.1"
    }
}
