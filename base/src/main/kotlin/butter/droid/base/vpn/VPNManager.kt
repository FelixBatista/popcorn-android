// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.vpn

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.RemoteException
import butter.droid.base.utils.PackageUtils
import butter.droid.base.utils.ThreadUtils
import ht.vpn.android.api.IOpenVPNAPIService
import ht.vpn.android.api.IOpenVPNStatusCallback
import timber.log.Timber
import java.io.IOException

/** Owns the optional OpenVPN service binding for the activity that requested it. */
class VPNManager private constructor(private val activity: Activity?) {
    enum class State { CONNECTED, CONNECTING, DISCONNECTED }
    interface Listener {
        fun onVPNServiceReady()
        fun onVPNStatusUpdate(state: State?, message: String?)
    }

    private var listener = activity as? Listener
    private var service: IOpenVPNAPIService? = null
    private var bound = false
    private var pendingRequest = 0
    var isVPNInstalled = false
        private set
    val isPermissionPending get() = pendingRequest != 0
    val isConnected: Boolean get() = try { service?.isConnectedOrConnecting == true } catch (e: RemoteException) {
        Timber.w(e, "Could not read VPN state"); false
    }

    private val callback = object : IOpenVPNStatusCallback.Stub() {
        override fun newStatus(uuid: String?, state: String?, message: String?, level: String?) {
            ThreadUtils.runOnUiThread {
                val status = when {
                    state.equals("CONNECTED", true) -> State.CONNECTED
                    state.equals("NOPROCESS", true) || state.equals("USER_VPN_PASSWORD_CANCELLED", true) -> State.DISCONNECTED
                    else -> State.CONNECTING
                }
                currentState = status
                listener?.onVPNStatusUpdate(status, message)
            }
        }
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            val host = activity ?: return
            val remote = IOpenVPNAPIService.Stub.asInterface(binder) ?: return
            service = remote
            try {
                val permission = remote.prepare(host.packageName)
                if (permission != null) {
                    pendingRequest = API_PERMISSION
                    host.startActivityForResult(permission, API_PERMISSION)
                } else remote.registerStatusCallback(callback)
                listener?.onVPNServiceReady()
                if (remote.isConnectedOrConnecting) listener?.onVPNStatusUpdate(State.CONNECTED, "")
            } catch (error: RemoteException) { Timber.w(error, "Could not prepare VPN service") }
        }

        override fun onServiceDisconnected(name: ComponentName) {
            service = null
            currentState = State.DISCONNECTED
            listener?.onVPNStatusUpdate(State.DISCONNECTED, null)
        }
    }

    private fun bind() {
        val host = activity ?: return
        isVPNInstalled = PackageUtils.isInstalled(host, PACKAGE_VPNHT)
        if (!isVPNInstalled) return
        val intent = Intent(IOpenVPNAPIService::class.java.name).setPackage(PACKAGE_VPNHT)
        bound = host.bindService(intent, connection, Context.BIND_AUTO_CREATE)
    }

    fun stop() {
        listener = null
        pendingRequest = 0
        try { service?.unregisterStatusCallback(callback) }
        catch (error: RemoteException) { Timber.w(error, "Could not unregister VPN callback") }
        if (bound) {
            activity?.unbindService(connection)
            bound = false
        }
        service = null
        if (latest === this) latest = null
    }

    fun connect() {
        val host = activity ?: return
        val remote = service ?: return
        try {
            val permission = remote.prepareVPNService()
            if (permission == null) startProfile()
            else {
                pendingRequest = PROFILE_PERMISSION
                host.startActivityForResult(permission, PROFILE_PERMISSION)
            }
        } catch (error: RemoteException) { Timber.w(error, "Could not connect VPN") }
    }

    fun disconnect() {
        try { service?.disconnect() }
        catch (error: RemoteException) { Timber.w(error, "Could not disconnect VPN") }
    }

    @Suppress("UNUSED_PARAMETER")
    fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode != pendingRequest) return
        pendingRequest = 0
        if (resultCode != Activity.RESULT_OK) return
        when (requestCode) {
            API_PERMISSION -> try { service?.registerStatusCallback(callback) }
                catch (error: RemoteException) { Timber.w(error, "Could not register VPN callback") }
            PROFILE_PERMISSION -> startProfile()
        }
    }

    private fun startProfile() {
        val host = activity ?: return
        val remote = service ?: return
        try {
            val config = host.assets.open("vpnht.conf").bufferedReader().use { it.readText() }
            remote.startVPN("Popcorn Time", config)
        } catch (error: IOException) { Timber.w(error, "Could not read VPN profile") }
        catch (error: RemoteException) { Timber.w(error, "Could not start VPN profile") }
    }

    companion object {
        const val PACKAGE_VPNHT = "ht.vpn.android"
        private const val PROFILE_PERMISSION = 1
        private const val API_PERMISSION = 2
        private var latest: VPNManager? = null
        @Volatile private var currentState = State.DISCONNECTED

        @JvmStatic fun start(activity: Activity): VPNManager {
            require(activity is Listener) { "Activity must implement VPNManager.Listener" }
            latest?.stop()
            return VPNManager(activity).also { latest = it; it.bind() }
        }
        @JvmStatic fun getLatestInstance(): VPNManager = latest ?: VPNManager(null).also { latest = it }
        @JvmStatic fun getCurrentState() = currentState
    }
}
