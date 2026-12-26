// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.pairing

import android.content.Context
import android.os.Handler
import android.os.Looper
import butter.droid.base.utils.LibraryStore
import butter.droid.base.vlc.RemotePlaybackBridge
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.json.JSONArray
import org.json.JSONObject
import org.popcorntime.shared.LibraryKey
import org.popcorntime.shared.LibraryKind
import org.popcorntime.shared.LibraryRecord
import org.popcorntime.shared.LibraryRecordCodec
import org.popcorntime.shared.ProfilePolicy
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** Requests run only after mutual TLS has verified a previously paired fingerprint. */
internal object PairingOperations {
    private const val BATCH = 8
    private val main = Handler(Looper.getMainLooper())
    private val commands = PairingCommandOrder()
    private val titleId = Regex("[A-Za-z0-9_-]{1,128}")
    private val episodeId = Regex("[A-Za-z0-9_:-]{1,160}")

    fun shareable(key: LibraryKey): Boolean =
        titleId.matches(key.titleId) && key.editionId == null && when (key.kind) {
            LibraryKind.MOVIE -> key.provider == "catalog:0" && key.episodeId == null
            LibraryKind.SERIES -> key.provider == "catalog:1" && key.episodeId == null
            LibraryKind.EPISODE -> key.provider == "catalog:1" && key.episodeId?.let(episodeId::matches) == true
            LibraryKind.LOCAL -> false
        }

    /** Recheck after waiting for UI or network, since the user can revoke access at any time. */
    fun authorized(context: Context, peer: PairedDevices.Device): Boolean {
        val devices = PairedDevices(context)
        return devices.enabled && LibraryStore.activeProfileId(context) == peer.profileId &&
            devices.find(peer.fingerprint)?.profileId == peer.profileId
    }

    private fun encode(record: LibraryRecord): JSONObject {
        require(record.collections.size <= 64) { "Um título pertence a mais de 64 coleções" }
        return JSONObject(LibraryRecordCodec.encode(record).toString())
    }
    private fun decode(value: JSONObject): LibraryRecord? = runCatching {
        LibraryRecordCodec.decode(Json.parseToJsonElement(value.toString()) as JsonObject)
    }.getOrNull()?.takeIf { shareable(it.key) && it.updatedAt <= System.currentTimeMillis() + 86_400_000L }

    fun handle(context: Context, peer: PairedDevices.Device, request: JSONObject): JSONObject {
        val active = LibraryStore.activeProfileId(context)
        if (!authorized(context, peer)) return PairingRuntime.failure("Selecione o perfil associado ou pareie novamente")
        val operation = request.optString("operation")
        if (operation == "push" || operation == "pull") return sync(context, peer, operation, request)
        if (operation == "handoff") return HandoffReceiver.receive(context, peer, request)
        return onMain {
            if (!authorized(context, peer)) return@onMain PairingRuntime.failure("A autorização mudou")
            val state = RemotePlaybackBridge.capture()
            if (state == null || state.profileId != active) return@onMain PairingRuntime.failure("Nenhuma reprodução disponível")
            if (operation != "state" && request.optString("session") != state.sessionId)
                return@onMain PairingRuntime.failure("A sessão mudou")
            if (operation !in setOf("state", "play", "pause", "seek"))
                return@onMain PairingRuntime.failure("Operação desconhecida")
            if (operation == "seek" && (!state.canSeek || request.optLong("position", -1) < 0))
                return@onMain PairingRuntime.failure("Busca indisponível")
            if (operation != "state" && !commands.accept(state.sessionId, peer.fingerprint, request.optLong("sequence", -1)))
                return@onMain PairingRuntime.failure("Comando repetido ou atrasado")
            when (operation) {
                "play" -> RemotePlaybackBridge.play(state.sessionId)
                "pause" -> RemotePlaybackBridge.pause(state.sessionId)
                "seek" -> {
                    if (!state.canSeek) return@onMain PairingRuntime.failure("Busca indisponível")
                    RemotePlaybackBridge.seek(state.sessionId, request.optLong("position", 0))
                }
                "state" -> Unit
                else -> return@onMain PairingRuntime.failure("Operação desconhecida")
            }
            PairingWire.message("ok").put("session", state.sessionId).put("position", state.positionMs)
                .put("duration", state.durationMs ?: JSONObject.NULL).put("playing", state.playing)
                .put("canSeek", state.canSeek).put("ready", state.ready)
        }
    }

    private fun sync(context: Context, peer: PairedDevices.Device, operation: String, request: JSONObject): JSONObject {
        val profileId = peer.profileId
        val profile = LibraryStore.activeProfile(context)
        val existing = LibraryStore.exportRecords(context, profileId).associateBy { it.key }
        if (operation == "push") {
            val records = request.optJSONArray("records") ?: return PairingRuntime.failure("Lote inválido")
            if (records.length() > BATCH) return PairingRuntime.failure("Lote muito grande")
            for (index in 0 until records.length()) {
                if (!authorized(context, peer)) return PairingRuntime.failure("A autorização mudou")
                val record = records.optJSONObject(index)?.let(::decode) ?: continue
                // Child profiles only accept ratings already verified on this device.
                if (profile.child && !ProfilePolicy.allows(profile, existing[record.key]?.rating)) continue
                val trusted = if (profile.child) record.copy(rating = existing[record.key]?.rating) else record
                LibraryStore.applyRecord(context, profileId, trusted)
            }
            return PairingWire.message("ok")
        }
        val offset = request.optInt("offset", 0).coerceAtLeast(0)
        val records = existing.values.filter { shareable(it.key) }.sortedBy { it.key.storageId }
        val page = records.drop(offset).take(BATCH)
        if (!authorized(context, peer)) return PairingRuntime.failure("A autorização mudou")
        val array = JSONArray()
        page.forEach { array.put(encode(it)) }
        return PairingWire.message("ok").put("records", array).put("more", offset + page.size < records.size)
    }

    fun synchronize(context: Context, device: LocalDevice): JSONObject {
        val profile = LibraryStore.activeProfile(context)
        val records = LibraryStore.exportRecords(context, profile.id).filter { shareable(it.key) }
        for (batch in records.chunked(BATCH)) {
            check(LibraryStore.activeProfileId(context) == profile.id) { "O perfil mudou" }
            val array = JSONArray()
            batch.forEach { array.put(encode(it)) }
            PairingClient.request(context, device, PairingWire.message("push").put("records", array))
        }
        var offset = 0
        do {
            val response = PairingClient.request(context, device, PairingWire.message("pull").put("offset", offset))
            val page = response.optJSONArray("records") ?: error("Resposta inválida")
            check(page.length() <= BATCH && (page.length() > 0 || !response.optBoolean("more"))) { "Resposta inválida" }
            val existing = if (profile.child) LibraryStore.exportRecords(context, profile.id).associateBy { it.key } else emptyMap()
            for (index in 0 until page.length()) {
                check(LibraryStore.activeProfileId(context) == profile.id) { "O perfil mudou" }
                val record = page.optJSONObject(index)?.let(::decode) ?: continue
                if (profile.child && !ProfilePolicy.allows(profile, existing[record.key]?.rating)) continue
                LibraryStore.applyRecord(context, profile.id,
                    if (profile.child) record.copy(rating = existing[record.key]?.rating) else record)
            }
            offset += page.length()
        } while (response.optBoolean("more"))
        return PairingWire.message("ok")
    }

    /** Complete a prepared, paused handoff and wait for the destination engine. */
    fun finishTransfer(context: Context, device: LocalDevice, session: String, position: Long, playing: Boolean): JSONObject {
        HandoffTransfer(object : HandoffTransfer.Transport {
            override fun state(): HandoffTransfer.State {
                val value = PairingClient.request(context, device, PairingWire.message("state"))
                return HandoffTransfer.State(value.optString("session"), value.optLong("position", -1),
                    value.optBoolean("playing"), value.optBoolean("canSeek"), value.optBoolean("ready"))
            }
            override fun command(operation: String, session: String, position: Long?) {
                PairingClient.request(context, device, PairingWire.command(operation, session, position))
            }
        }).complete(session, position, playing)
        return PairingWire.message("ok")
    }

    fun encodeKey(key: LibraryKey): JSONObject = encode(LibraryRecord(key, updatedAt = 1))
    fun decodeKey(value: JSONObject): LibraryKey? = decode(value)?.key

    internal fun <T> onMain(action: () -> T): T {
        if (Looper.myLooper() == Looper.getMainLooper()) return action()
        val result = AtomicReference<Result<T>>()
        val done = CountDownLatch(1)
        main.post { result.set(runCatching(action)); done.countDown() }
        check(done.await(5, TimeUnit.SECONDS)) { "Tempo esgotado" }
        return result.get().getOrThrow()
    }
}
