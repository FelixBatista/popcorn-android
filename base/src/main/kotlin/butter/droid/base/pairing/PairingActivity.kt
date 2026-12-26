// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.pairing

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import butter.droid.base.utils.LibraryStore
import butter.droid.base.vlc.RemotePlaybackBridge
import org.json.JSONObject
import java.util.ArrayDeque
import java.util.concurrent.atomic.AtomicBoolean

/** Explicit local pairing and remote control while the app is visible. */
class PairingActivity : Activity() {
    private lateinit var list: LinearLayout
    private lateinit var status: TextView
    private lateinit var toggle: Switch
    private val found = linkedMapOf<String, LocalDevice>()
    private val pending = ArrayDeque<NsdServiceInfo>()
    private var resolving = false
    private var discovery: NsdManager.DiscoveryListener? = null
    private var multicast: WifiManager.MulticastLock? = null
    private var visible = false
    private val peers by lazy { PairedDevices(this) }
    private val nsd by lazy { getSystemService(Context.NSD_SERVICE) as NsdManager }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Dispositivos pareados"
        val padding = (20 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, padding, padding, padding)
        }
        toggle = Switch(this).apply {
            text = "Permitir dispositivos na rede local"
            isChecked = peers.enabled
            setOnCheckedChangeListener { _, enabled ->
                peers.enabled = enabled
                PairingRuntime.refresh()
                if (enabled && visible) discover() else stopDiscovery()
                render()
            }
        }
        root.addView(toggle)
        status = TextView(this).also(root::addView)
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(ScrollView(this).apply { addView(list) })
        setContentView(root)
        render()
    }

    override fun onResume() {
        super.onResume()
        visible = true
        PairingRuntime.prompt = this
        if (peers.enabled) discover()
    }

    override fun onPause() {
        visible = false
        if (PairingRuntime.prompt === this) PairingRuntime.prompt = null
        stopDiscovery()
        super.onPause()
    }

    private fun discover() {
        if (discovery != null) return
        found.clear()
        pending.clear()
        multicast = (applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager)
            ?.createMulticastLock("popcorn-local-discovery")?.apply { setReferenceCounted(false); acquire() }
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(type: String) = Unit
            override fun onStartDiscoveryFailed(type: String, error: Int) = runOnUiThread {
                if (discovery === this) { stopDiscovery(); status.text = "A descoberta local está indisponível." }
            }
            override fun onStopDiscoveryFailed(type: String, error: Int) = Unit
            override fun onDiscoveryStopped(type: String) = Unit
            override fun onServiceFound(info: NsdServiceInfo) = runOnUiThread {
                if (discovery === this) { pending.add(info); resolveNext(this) }
            }
            override fun onServiceLost(info: NsdServiceInfo) = runOnUiThread {
                found.entries.removeAll { it.value.name == info.serviceName }
                render()
            }
        }
        discovery = listener
        runCatching { nsd.discoverServices(PairingRuntime.SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener) }
            .onFailure { stopDiscovery(); status.text = "A descoberta local está indisponível." }
    }

    @Suppress("DEPRECATION")
    private fun resolveNext(listener: NsdManager.DiscoveryListener) {
        if (resolving || discovery !== listener || pending.isEmpty()) return
        val info = pending.removeFirst()
        resolving = true
        val callback = object : NsdManager.ResolveListener {
            override fun onResolveFailed(service: NsdServiceInfo, error: Int) = done(null)
            override fun onServiceResolved(service: NsdServiceInfo) = done(service)
            private fun done(service: NsdServiceInfo?) = runOnUiThread {
                resolving = false
                if (discovery === listener && service != null) {
                    val fingerprint = service.attributes["fingerprint"]?.toString(Charsets.UTF_8).orEmpty()
                    val host = service.host
                    if (fingerprint.matches(Regex("[0-9a-f]{64}")) && host != null && service.port > 0) {
                        found[fingerprint] = LocalDevice(service.serviceName, fingerprint, host, service.port)
                        render()
                    }
                }
                resolveNext(listener)
            }
        }
        runCatching { nsd.resolveService(info, callback) }.onFailure { resolving = false; resolveNext(listener) }
    }

    private fun stopDiscovery() {
        discovery?.let { runCatching { nsd.stopServiceDiscovery(it) } }
        discovery = null
        pending.clear()
        found.clear()
        multicast?.let { if (it.isHeld) it.release() }
        multicast = null
    }

    private fun render() {
        if (!::list.isInitialized) return
        list.removeAllViews()
        if (!peers.enabled) {
            status.text = "Ative a descoberta nos dois dispositivos."
        } else {
            status.text = "Selecione um dispositivo na mesma rede."
            found.values.forEach { device ->
                button(device.name + if (peers.find(device.fingerprint) != null) " · Pareado" else " · Parear") {
                    if (peers.find(device.fingerprint) == null) pair(device) else actions(device)
                }
            }
        }
        peers.all().forEach { peer ->
            button("Revogar ${peer.name}") {
                AlertDialog.Builder(this).setMessage("Revogar este dispositivo?")
                    .setNegativeButton("Cancelar", null)
                    .setPositiveButton("Revogar") { _, _ -> peers.remove(peer.fingerprint); render() }.show()
            }
        }
    }

    private fun button(label: String, action: () -> Unit) {
        list.addView(Button(this).apply { text = label; isFocusable = true; setOnClickListener { action() } })
    }

    private fun pair(device: LocalDevice) {
        perform({ PairingClient.pair(applicationContext, device) { own, other, reply ->
            confirmFingerprints(own, other, reply)
        } }) { render() }
    }

    internal fun confirmIncoming(name: String, own: String, other: String, reply: (String?) -> Unit) {
        confirmFingerprints(own, other) { accepted ->
            reply(if (accepted) LibraryStore.activeProfileId(this) else null)
        }
    }

    private fun confirmFingerprints(own: String, other: String, reply: (Boolean) -> Unit) {
        if (!visible || isFinishing) { reply(false); return }
        val answered = AtomicBoolean()
        fun answer(value: Boolean) { if (answered.compareAndSet(false, true)) reply(value) }
        val fingerprints = listOf(own, other).sorted().joinToString("\n\n") { PairingIdentity.display(it) }
        AlertDialog.Builder(this).setTitle("Confirmar identidade")
            .setMessage("Confira se as duas impressões abaixo são iguais às exibidas no outro dispositivo.\n\n$fingerprints")
            .setNegativeButton("Cancelar") { _, _ -> answer(false) }
            .setPositiveButton("Confirmar") { _, _ -> answer(true) }
            .setOnDismissListener { answer(false) }.show()
    }

    private fun actions(device: LocalDevice) {
        val labels = arrayOf("Estado da reprodução", "Sincronizar biblioteca", "Transferir reprodução")
        AlertDialog.Builder(this).setTitle(device.name).setItems(labels) { _, choice ->
            when (choice) {
                0 -> requestState(device)
                1 -> perform({ PairingOperations.synchronize(applicationContext, device) })
                2 -> transfer(device)
            }
        }.setNegativeButton("Fechar", null).show()
    }

    private fun requestState(device: LocalDevice) {
        perform({ PairingClient.request(applicationContext, device, PairingWire.message("state")) }) { state ->
            val session = state.optString("session")
            val position = state.optLong("position")
            val labels = arrayOf(if (state.optBoolean("playing")) "Pausar" else "Reproduzir", "Voltar 10 s", "Avançar 10 s")
            AlertDialog.Builder(this).setTitle("Controle remoto").setItems(labels) { _, choice ->
                val op = if (choice == 0) if (state.optBoolean("playing")) "pause" else "play" else "seek"
                val target = when (choice) { 1 -> position - 10000; 2 -> position + 10000; else -> position }
                perform({ PairingClient.request(applicationContext, device,
                    PairingWire.command(op, session, target.coerceAtLeast(0))) }) {
                    requestState(device)
                }
            }.setNegativeButton("Fechar", null).show()
        }
    }

    private fun transfer(device: LocalDevice) {
        val state = RemotePlaybackBridge.capture()
        val key = state?.mediaKey
        val edition = state?.editionId
        if (state == null || !state.ready || key == null || !PairingOperations.shareable(key) || !PairingEdition.valid(edition)) {
            status.text = "Abra uma edição identificada de um filme ou episódio antes de transferir."
            return
        }
        val message = PairingWire.message("handoff").put("key", PairingOperations.encodeKey(key))
            .put("edition", edition).put("position", state.positionMs)
        perform({ PairingClient.request(applicationContext, device, message) }) { response ->
            val current = RemotePlaybackBridge.capture()
            if (current?.sessionId != state.sessionId || !current.ready) {
                status.text = "O dispositivo de origem mudou de sessão."
                return@perform
            }
            val wasPlaying = current.playing
            if (wasPlaying) RemotePlaybackBridge.pause(state.sessionId)
            val session = response.optString("session")
            status.text = "Confirmando a reprodução no destino…"
            PairingClient.run({ PairingOperations.finishTransfer(applicationContext, device, session, current.positionMs, wasPlaying) }) { result ->
                result.onSuccess { if (visible && !isFinishing) status.text = "Reprodução transferida." }
                    .onFailure {
                        if (wasPlaying) RemotePlaybackBridge.play(state.sessionId)
                        if (visible && !isFinishing) status.text = it.message ?: "A origem foi preservada."
                    }
            }
        }
    }

    private fun perform(action: () -> JSONObject, success: (JSONObject) -> Unit = { status.text = "Operação concluída." }) {
        status.text = "Conectando…"
        PairingClient.run(action) { result ->
            if (!visible || isFinishing) return@run
            result.onSuccess(success).onFailure { status.text = it.message ?: "Falha na conexão." }
        }
    }
}
