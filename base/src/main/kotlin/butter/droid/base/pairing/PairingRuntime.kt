// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.pairing

import android.app.Activity
import android.app.Application
import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import butter.droid.base.utils.LibraryStore
import butter.droid.base.providers.media.models.Show
import butter.droid.base.torrent.StreamInfo
import org.json.JSONObject
import java.lang.ref.WeakReference
import java.net.InetAddress
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket

/** Publishes a local endpoint while the app is visible and the user has enabled it. */
object PairingRuntime : Application.ActivityLifecycleCallbacks {
    internal const val SERVICE_TYPE = "_popcorntime._tcp."
    const val HANDOFF_POSITION = "local_handoff_position"
    const val HANDOFF_PAUSED = "local_handoff_paused"
    internal var launcher: ((Activity, StreamInfo, Show?, Long, Boolean) -> Unit)? = null
        private set
    private val main = Handler(Looper.getMainLooper())
    private val workers = Executors.newFixedThreadPool(4)
    private val generation = AtomicInteger()
    private val sockets = Collections.newSetFromMap(ConcurrentHashMap<SSLSocket, Boolean>())
    private var application: Application? = null
    private var foregroundCount = 0
    private var activity = WeakReference<Activity>(null)
    private var server: SSLServerSocket? = null
    private var registration: NsdManager.RegistrationListener? = null
    private var starting = false
    internal var prompt: PairingActivity? = null

    fun install(app: Application, launch: (Activity, StreamInfo, Show?, Long, Boolean) -> Unit) {
        if (application != null) return
        application = app
        launcher = launch
        app.registerActivityLifecycleCallbacks(this)
    }

    fun refresh() {
        check(Looper.myLooper() == Looper.getMainLooper())
        val app = application ?: return
        if (foregroundCount == 0 || !PairedDevices(app).enabled) {
            stop(app)
            return
        }
        if (server != null || starting) return
        starting = true
        val ticket = generation.incrementAndGet()
        workers.execute {
            val result = runCatching {
                val identity = PairingIdentity.load(app)
                val socket = identity.context().serverSocketFactory.createServerSocket(0) as SSLServerSocket
                socket.needClientAuth = true
                socket.enabledProtocols = arrayOf("TLSv1.2")
                identity to socket
            }
            main.post {
                if (ticket != generation.get()) {
                    result.getOrNull()?.second?.close()
                    return@post
                }
                starting = false
                val (identity, socket) = result.getOrNull() ?: return@post
                server = socket
                advertise(app, identity.fingerprint, socket.localPort)
                Thread({ accept(app, socket, ticket) }, "popcorn-pairing-listener").apply { isDaemon = true; start() }
            }
        }
    }

    private fun advertise(context: Context, fingerprint: String, port: Int) {
        val nsd = context.getSystemService(Context.NSD_SERVICE) as NsdManager
        val info = NsdServiceInfo().apply {
            serviceName = "Popcorn Time " + android.os.Build.MODEL.take(35)
            serviceType = SERVICE_TYPE
            this.port = port
            setAttribute("fingerprint", fingerprint)
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) = Unit
            override fun onRegistrationFailed(info: NsdServiceInfo, error: Int) = Unit
            override fun onServiceUnregistered(info: NsdServiceInfo) = Unit
            override fun onUnregistrationFailed(info: NsdServiceInfo, error: Int) = Unit
        }
        runCatching { nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener); registration = listener }
    }

    private fun stop(context: Context) {
        generation.incrementAndGet()
        starting = false
        runCatching { server?.close() }
        server = null
        sockets.forEach { runCatching { it.close() } }
        registration?.let { listener ->
            runCatching { (context.getSystemService(Context.NSD_SERVICE) as NsdManager).unregisterService(listener) }
        }
        registration = null
    }

    private fun accept(context: Context, listener: SSLServerSocket, ticket: Int) {
        while (generation.get() == ticket) {
            val socket = try { listener.accept() as SSLSocket } catch (_: Exception) { break }
            if (!PairingWire.isLocal(socket.inetAddress) || sockets.size >= 3) {
                socket.close()
                continue
            }
            sockets.add(socket)
            workers.execute {
                try {
                    socket.use {
                        it.soTimeout = 10000
                        it.startHandshake()
                        val fingerprint = PairingWire.peer(it)
                        val peers = PairedDevices(context)
                        if (!peers.enabled || generation.get() != ticket) return@use
                        val request = PairingWire.read(it)
                        it.soTimeout = 210000
                        val response = if (request.optInt("version") != PairingWire.VERSION) {
                            failure("Versão incompatível")
                        } else if (request.optString("operation") == "pair") {
                            pair(context, it, fingerprint, request, ticket)
                        } else {
                            val peer = peers.find(fingerprint)
                            if (peer == null) failure("Dispositivo não pareado")
                            else PairingOperations.handle(context, peer, request)
                        }
                        PairingWire.write(it, response)
                    }
                } catch (_: Exception) {
                    // A disconnected or rejected peer has no operation to complete.
                } finally {
                    sockets.remove(socket)
                }
            }
        }
    }

    private fun pair(context: Context, socket: SSLSocket, fingerprint: String, request: JSONObject, ticket: Int): JSONObject {
        val own = PairingIdentity.load(context).fingerprint
        val name = request.optString("name", "Dispositivo").take(80)
        val approval = CountDownLatch(1)
        var acceptedProfile: String? = null
        main.post {
            val screen = prompt
            if (screen == null || generation.get() != ticket) approval.countDown()
            else screen.confirmIncoming(name, own, fingerprint) { profile ->
                acceptedProfile = profile
                approval.countDown()
            }
        }
        if (!approval.await(75, TimeUnit.SECONDS) || acceptedProfile == null) return failure("Pareamento cancelado")
        val confirmation = PairingWire.read(socket)
        if (confirmation.optInt("version") != PairingWire.VERSION || confirmation.optString("operation") != "confirm" || generation.get() != ticket ||
            !PairedDevices(context).enabled ||
            acceptedProfile != LibraryStore.activeProfileId(context)) return failure("Pareamento cancelado")
        PairedDevices(context).save(PairedDevices.Device(fingerprint, name, acceptedProfile!!))
        return PairingWire.message("ok")
    }

    internal fun currentActivity(): Activity? = activity.get()?.takeUnless { it.isFinishing || it.isDestroyed }
    internal fun failure(message: String) = PairingWire.message("error").put("message", message)

    override fun onActivityStarted(value: Activity) {
        foregroundCount++
        activity = WeakReference(value)
        refresh()
    }
    override fun onActivityResumed(value: Activity) { activity = WeakReference(value) }
    override fun onActivityPaused(value: Activity) = Unit
    override fun onActivityStopped(value: Activity) {
        foregroundCount = (foregroundCount - 1).coerceAtLeast(0)
        if (activity.get() === value) activity.clear()
        refresh()
    }
    override fun onActivityCreated(value: Activity, state: Bundle?) = Unit
    override fun onActivitySaveInstanceState(value: Activity, state: Bundle) = Unit
    override fun onActivityDestroyed(value: Activity) = Unit
}

internal data class LocalDevice(val name: String, val fingerprint: String, val host: InetAddress, val port: Int)

internal object PairingClient {
    private val workers = Executors.newFixedThreadPool(2)
    private val main = Handler(Looper.getMainLooper())

    fun run(action: () -> JSONObject, result: (Result<JSONObject>) -> Unit) {
        workers.execute {
            val response = runCatching { action() }
            main.post { result(response) }
        }
    }

    fun request(context: Context, device: LocalDevice, message: JSONObject): JSONObject {
        val peer = PairedDevices(context).find(device.fingerprint) ?: error("Dispositivo não pareado")
        check(PairingOperations.authorized(context, peer)) { "Selecione o perfil associado ou pareie novamente" }
        return PairingWire.connect(PairingIdentity.load(context), device.host, device.port, peer.fingerprint).use {
            check(PairingOperations.authorized(context, peer)) { "A autorização mudou" }
            PairingWire.write(it, message)
            PairingWire.read(it).also { response ->
                check(PairingOperations.authorized(context, peer)) { "A autorização mudou" }
                check(response.optInt("version") == PairingWire.VERSION && response.optString("operation") == "ok") {
                    response.optString("message", "Resposta inválida")
                }
            }
        }
    }

    fun pair(context: Context, device: LocalDevice, confirm: (String, String, (Boolean) -> Unit) -> Unit): JSONObject {
        check(PairedDevices(context).enabled) { "Ative o pareamento local" }
        val identity = PairingIdentity.load(context)
        check(identity.fingerprint != device.fingerprint) { "Este é o próprio dispositivo" }
        val profile = LibraryStore.activeProfileId(context)
        return PairingWire.connect(identity, device.host, device.port, device.fingerprint).use { socket ->
            val peer = PairingWire.peer(socket)
            PairingWire.write(socket, PairingWire.message("pair").put("name", android.os.Build.MODEL))
            val latch = CountDownLatch(1)
            var accepted = false
            main.post { confirm(identity.fingerprint, peer) { yes -> accepted = yes; latch.countDown() } }
            check(latch.await(75, TimeUnit.SECONDS) && accepted) { "Pareamento cancelado" }
            check(profile == LibraryStore.activeProfileId(context) && PairedDevices(context).enabled) { "A autorização mudou" }
            PairingWire.write(socket, PairingWire.message("confirm"))
            val response = PairingWire.read(socket)
            check(response.optString("operation") == "ok") { response.optString("message", "Pareamento recusado") }
            check(profile == LibraryStore.activeProfileId(context) && PairedDevices(context).enabled) { "A autorização mudou" }
            PairedDevices(context).save(PairedDevices.Device(peer, device.name, profile))
            response
        }
    }
}
