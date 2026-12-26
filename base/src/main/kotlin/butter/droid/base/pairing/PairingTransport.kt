// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.pairing

import android.content.Context
import android.security.KeyPairGeneratorSpec
import org.json.JSONObject
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.math.BigInteger
import java.net.InetAddress
import java.net.InetSocketAddress
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.Calendar
import javax.net.ssl.*
import javax.security.auth.x500.X500Principal

/** Mutual TLS identities stay in Android Keystore. New peers require on-screen approval. */
internal class PairingIdentity private constructor(
    val fingerprint: String,
    private val key: PrivateKey,
    private val chain: Array<X509Certificate>,
) {
    fun context(): SSLContext {
        val keys = object : X509KeyManager {
            override fun getClientAliases(keyType: String?, issuers: Array<out java.security.Principal>?) = arrayOf(ALIAS)
            override fun chooseClientAlias(keyType: Array<out String>?, issuers: Array<out java.security.Principal>?, socket: java.net.Socket?) = ALIAS
            override fun getServerAliases(keyType: String?, issuers: Array<out java.security.Principal>?) = arrayOf(ALIAS)
            override fun chooseServerAlias(keyType: String?, issuers: Array<out java.security.Principal>?, socket: java.net.Socket?) = ALIAS
            override fun getPrivateKey(alias: String?) = if (alias == ALIAS) key else null
            override fun getCertificateChain(alias: String?) = if (alias == ALIAS) chain else null
        }
        // The TLS handshake proves possession of each key. The caller must verify the
        // certificate fingerprint before sending commands or accepting any request.
        val handshake = object : X509TrustManager {
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                if (chain.isNullOrEmpty()) throw java.security.cert.CertificateException("Missing client certificate")
            }
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                if (chain.isNullOrEmpty()) throw java.security.cert.CertificateException("Missing server certificate")
            }
        }
        return SSLContext.getInstance("TLS").apply { init(arrayOf(keys), arrayOf(handshake), SecureRandom()) }
    }

    companion object {
        private const val ALIAS = "popcorn-local-pairing-v1"

        @Synchronized fun load(context: Context): PairingIdentity {
            val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            if (!store.containsAlias(ALIAS)) {
                val start = Calendar.getInstance()
                val end = Calendar.getInstance().apply { add(Calendar.YEAR, 30) }
                @Suppress("DEPRECATION")
                val spec = KeyPairGeneratorSpec.Builder(context.applicationContext)
                    .setAlias(ALIAS)
                    .setSubject(X500Principal("CN=Popcorn Time Local"))
                    .setSerialNumber(BigInteger.ONE)
                    .setStartDate(start.time)
                    .setEndDate(end.time)
                    .build()
                KeyPairGenerator.getInstance("RSA", "AndroidKeyStore").apply { initialize(spec) }.generateKeyPair()
                store.load(null)
            }
            val chain = store.getCertificateChain(ALIAS).map { it as X509Certificate }.toTypedArray()
            val key = store.getKey(ALIAS, null) as PrivateKey
            return PairingIdentity(fingerprint(chain.first()), key, chain)
        }

        fun fingerprint(certificate: X509Certificate): String =
            MessageDigest.getInstance("SHA-256").digest(certificate.encoded).joinToString("") { "%02x".format(it.toInt() and 255) }

        fun display(fingerprint: String): String = fingerprint.uppercase().chunked(4).joinToString(" ")
    }
}

internal object PairingWire {
    private const val MAX_FRAME = 256 * 1024
    const val VERSION = 2

    fun write(socket: SSLSocket, message: JSONObject) {
        val bytes = message.toString().toByteArray(Charsets.UTF_8)
        require(bytes.size <= MAX_FRAME) { "Mensagem muito grande" }
        DataOutputStream(socket.outputStream).apply {
            writeInt(bytes.size)
            write(bytes)
            flush()
        }
    }

    fun read(socket: SSLSocket): JSONObject {
        val input = DataInputStream(socket.inputStream)
        val size = input.readInt()
        if (size !in 2..MAX_FRAME) throw IOException("Tamanho de mensagem inválido")
        val bytes = ByteArray(size)
        input.readFully(bytes)
        return JSONObject(bytes.toString(Charsets.UTF_8))
    }

    fun message(operation: String) = JSONObject().put("version", VERSION).put("operation", operation)

    fun command(operation: String, session: String, position: Long? = null): JSONObject =
        message(operation).put("session", session).put("sequence", PairingCommandOrder.next()).apply {
            if (position != null) put("position", position)
        }

    fun peer(socket: SSLSocket): String =
        PairingIdentity.fingerprint(socket.session.peerCertificates.first() as X509Certificate)

    fun connect(identity: PairingIdentity, host: InetAddress, port: Int, expected: String?): SSLSocket {
        require(isLocal(host)) { "O dispositivo precisa estar na rede local" }
        val socket = identity.context().socketFactory.createSocket() as SSLSocket
        try {
            socket.enabledProtocols = arrayOf("TLSv1.2")
            socket.connect(InetSocketAddress(host, port), 8000)
            socket.soTimeout = 10000
            socket.startHandshake()
            if (expected != null && peer(socket) != expected) throw IOException("A identidade do dispositivo mudou")
            socket.soTimeout = 210000
            return socket
        } catch (failure: Exception) {
            socket.close()
            throw failure
        }
    }

    fun isLocal(address: InetAddress): Boolean = address.isLoopbackAddress || address.isLinkLocalAddress ||
        address.isSiteLocalAddress || (address.address.size == 16 && (address.address[0].toInt() and 0xfe) == 0xfc)
}

/** Only fingerprints and local profile associations are persisted. */
internal class PairedDevices(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences("local_paired_devices", Context.MODE_PRIVATE)
    var enabled: Boolean
        get() = preferences.getBoolean("enabled", false)
        set(value) { preferences.edit().putBoolean("enabled", value).apply() }

    data class Device(val fingerprint: String, val name: String, val profileId: String)

    @Synchronized fun all(): List<Device> = try {
        val json = JSONObject(preferences.getString("devices", "{}") ?: "{}")
        json.keys().asSequence().mapNotNull { fingerprint ->
            val entry = json.optJSONObject(fingerprint) ?: return@mapNotNull null
            Device(fingerprint, entry.optString("name"), entry.optString("profile"))
        }.toList()
    } catch (_: Exception) { emptyList() }

    fun find(fingerprint: String) = all().firstOrNull { it.fingerprint == fingerprint }

    @Synchronized fun save(device: Device) {
        require(device.fingerprint.matches(Regex("[0-9a-f]{64}")) && device.profileId.isNotBlank())
        val devices = all().filterNot { it.fingerprint == device.fingerprint } + device
        persist(devices)
    }

    @Synchronized fun remove(fingerprint: String) = persist(all().filterNot { it.fingerprint == fingerprint })

    private fun persist(devices: List<Device>) {
        val json = JSONObject()
        devices.forEach {
            json.put(it.fingerprint, JSONObject().put("name", it.name.take(80)).put("profile", it.profileId))
        }
        preferences.edit().putString("devices", json.toString()).apply()
    }
}
