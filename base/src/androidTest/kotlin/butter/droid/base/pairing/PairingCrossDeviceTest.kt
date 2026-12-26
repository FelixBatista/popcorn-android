// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.pairing

import android.database.sqlite.SQLiteDatabase
import butter.droid.base.utils.LibraryStore
import org.json.JSONArray
import org.popcorntime.shared.LibraryKey
import org.popcorntime.shared.LibraryKind
import org.popcorntime.shared.LibraryRecord
import org.popcorntime.shared.LibraryRecordCodec
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.json.JSONObject
import android.os.Bundle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.net.InetAddress
import java.net.InetSocketAddress
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket

/** Run once per emulator with the role and pinned peer supplied by the test script. */
@RunWith(AndroidJUnit4::class)
class PairingCrossDeviceTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val args get() = InstrumentationRegistry.getArguments()
    private val identity get() = PairingIdentity.load(instrumentation.targetContext)

    @Test fun reportIdentity() {
        instrumentation.sendStatus(0, Bundle().apply { putString("fingerprint", identity.fingerprint) })
    }

    @Test fun exchangeBetweenDistinctDevices() {
        val role = args.getString("pairingRole")
        assumeTrue(role == "server" || role == "client")
        val expected = checkNotNull(args.getString("peerFingerprint"))
        val local = identity
        assertNotEquals(local.fingerprint, expected)
        if (role == "server") {
            val server = local.context().serverSocketFactory.createServerSocket() as SSLServerSocket
            server.use {
                it.needClientAuth = true
                it.enabledProtocols = arrayOf("TLSv1.2")
                it.soTimeout = 45000
                it.bind(InetSocketAddress(InetAddress.getLoopbackAddress(), PORT))
                instrumentation.sendStatus(0, Bundle().apply { putString("PAIRING_SERVER_READY", "true") })
                (it.accept() as SSLSocket).use { socket ->
                    socket.soTimeout = 10000
                    socket.startHandshake()
                    assertEquals(expected, PairingWire.peer(socket))
                    val request = PairingWire.read(socket)
                    assertEquals("state", request.optString("operation"))
                    PairingWire.write(socket, PairingWire.message("ok").put("nonce", request.getString("nonce")))
                }
            }
        } else {
            PairingWire.connect(local, InetAddress.getLoopbackAddress(), PORT, expected).use { socket ->
                val nonce = java.util.UUID.randomUUID().toString()
                PairingWire.write(socket, PairingWire.message("state").put("nonce", nonce))
                val response = PairingWire.read(socket)
                assertEquals("ok", response.optString("operation"))
                assertEquals(nonce, response.getString("nonce"))
            }
        }
    }

    /** Opt-in integration test of the actual request handler over mutually authenticated TLS. */
    @Test fun libraryBetweenDistinctDevices() {
        val role = args.getString("pairingRole")
        assumeTrue(role == "server" || role == "client")
        val expected = checkNotNull(args.getString("peerFingerprint"))
        val runId = checkNotNull(args.getString("pairingRunId"))
        check(runId.matches(Regex("[a-f0-9]{32}")))
        val context = instrumentation.targetContext
        val local = identity
        assertNotEquals(local.fingerprint, expected)
        val key = LibraryKey("catalog:0", LibraryKind.MOVIE, "acceptance_$runId")
        fun decode(obj: JSONObject): LibraryRecord =
            checkNotNull(LibraryRecordCodec.decode(Json.parseToJsonElement(obj.toString()) as JsonObject))
        fun recordJson(record: LibraryRecord) = JSONObject(LibraryRecordCodec.encode(record).toString())
        if (role == "server") {
            val devices = PairedDevices(context)
            val previous = devices.find(expected)
            val enabled = devices.enabled
            check(!LibraryStore.activeProfile(context).child) { "Use an adult profile for acceptance" }
            val original = LibraryStore.activeProfileId(context)
            val profile = checkNotNull(LibraryStore.createProfile(context, "Acceptance $runId", false, null, null)).id
            val peer = PairedDevices.Device(expected, "Acceptance", profile)
            try {
                check(LibraryStore.switchProfile(context, profile))
                devices.save(peer)
                devices.enabled = true
                val server = local.context().serverSocketFactory.createServerSocket() as SSLServerSocket
                server.use {
                    it.needClientAuth = true
                    it.enabledProtocols = arrayOf("TLSv1.2")
                    it.soTimeout = 45000
                    it.bind(InetSocketAddress(InetAddress.getLoopbackAddress(), PORT))
                    instrumentation.sendStatus(0, Bundle().apply { putString("PAIRING_SERVER_READY", "true") })
                    var pushes = 0
                    var revoked = false
                    while (true) {
                        (it.accept() as SSLSocket).use { socket ->
                            socket.soTimeout = 10000
                            socket.startHandshake()
                            val fingerprint = PairingWire.peer(socket)
                            assertEquals(expected, fingerprint)
                            val request = PairingWire.read(socket)
                            val found = devices.find(fingerprint)
                            val response = if (found == null) PairingRuntime.failure("Dispositivo não pareado")
                                else PairingOperations.handle(context, found, request)
                            PairingWire.write(socket, response)
                            if (request.optString("operation") == "push" && ++pushes == 2) {
                                val deleted = LibraryStore.exportRecords(context, profile).first { it.key == key }
                                assertTrue(deleted.deleted)
                                devices.remove(expected)
                                revoked = true
                            }
                            if (revoked && found == null) break
                        }
                    }
                }
            } finally {
                devices.remove(expected)
                if (previous != null) devices.save(previous)
                devices.enabled = enabled
                check(LibraryStore.switchProfile(context, original))
                // Remove only the isolated profile created by this test.
                val db = SQLiteDatabase.openDatabase(context.getDatabasePath("streaming-library.db").path,
                    null, SQLiteDatabase.OPEN_READWRITE)
                try {
                    db.beginTransaction()
                    try {
                        for (table in listOf("members", "collections", "entries")) {
                            db.delete(table, "profile=?", arrayOf(profile))
                        }
                        db.delete("profiles", "id=?", arrayOf(profile))
                        db.setTransactionSuccessful()
                    } finally { db.endTransaction() }
                } finally { db.close() }
            }
        } else {
            fun exchange(request: JSONObject): JSONObject =
                PairingWire.connect(local, InetAddress.getLoopbackAddress(), PORT, expected).use { socket ->
                    PairingWire.write(socket, request)
                    PairingWire.read(socket)
                }
            val record = LibraryRecord(key, title = "Synthetic acceptance", rating = 0,
                positionMs = 1234, durationMs = 60000, favorite = true, updatedAt = System.currentTimeMillis())
            fun push(value: LibraryRecord) = exchange(PairingWire.message("push")
                .put("records", JSONArray().put(recordJson(value))))
            assertEquals("ok", push(record).optString("operation"))
            var offset = 0
            var found: LibraryRecord? = null
            do {
                val pulled = exchange(PairingWire.message("pull").put("offset", offset))
                assertEquals("ok", pulled.optString("operation"))
                val rows = pulled.getJSONArray("records")
                found = (0 until rows.length()).map { decode(rows.getJSONObject(it)) }.firstOrNull { it.key == key }
                offset += rows.length()
                check(rows.length() > 0 || !pulled.optBoolean("more"))
            } while (found == null && pulled.optBoolean("more"))
            assertEquals(record, found)
            assertEquals("ok", push(record.copy(deleted = true, favorite = false, positionMs = 0,
                updatedAt = record.updatedAt + 1)).optString("operation"))
            assertEquals("error", exchange(PairingWire.message("pull").put("offset", 0)).optString("operation"))
        }
    }

    companion object { private const val PORT = 39371 }
}
