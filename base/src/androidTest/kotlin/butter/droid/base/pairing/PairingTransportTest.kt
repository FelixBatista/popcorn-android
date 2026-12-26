package butter.droid.base.pairing

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.net.InetAddress
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLServerSocket

@RunWith(AndroidJUnit4::class)
class PairingTransportTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun mutualTlsChecksThePinnedIdentityAndExchangesFrames() {
        val identity = PairingIdentity.load(context)
        val server = identity.context().serverSocketFactory.createServerSocket(0) as SSLServerSocket
        server.needClientAuth = true
        server.enabledProtocols = arrayOf("TLSv1.2")
        val executor = Executors.newSingleThreadExecutor()
        try {
            val result = executor.submit<String> {
                (server.accept() as javax.net.ssl.SSLSocket).use { socket ->
                    socket.soTimeout = 10000
                    socket.startHandshake()
                    assertEquals(identity.fingerprint, PairingWire.peer(socket))
                    val request = PairingWire.read(socket)
                    PairingWire.write(socket, PairingWire.message("ok"))
                    request.optString("operation")
                }
            }
            PairingWire.connect(identity, InetAddress.getLoopbackAddress(), server.localPort, identity.fingerprint).use {
                PairingWire.write(it, PairingWire.message("state"))
                assertEquals("ok", PairingWire.read(it).optString("operation"))
            }
            assertEquals("state", result.get(15, TimeUnit.SECONDS))
        } finally {
            server.close()
            executor.shutdownNow()
        }
    }

    @Test fun rejectsChangedFingerprintAndNonLocalAddresses() {
        val identity = PairingIdentity.load(context)
        val server = identity.context().serverSocketFactory.createServerSocket(0) as SSLServerSocket
        server.needClientAuth = true
        server.enabledProtocols = arrayOf("TLSv1.2")
        val executor = Executors.newSingleThreadExecutor()
        try {
            val result = executor.submit {
                (server.accept() as javax.net.ssl.SSLSocket).use { it.startHandshake() }
            }
            assertTrue(runCatching {
                PairingWire.connect(identity, InetAddress.getLoopbackAddress(), server.localPort, "wrong").close()
            }.isFailure)
            result.get(15, TimeUnit.SECONDS)
            assertFalse(PairingWire.isLocal(InetAddress.getByName("8.8.8.8")))
            assertTrue(PairingWire.isLocal(InetAddress.getByName("192.168.1.1")))
        } finally {
            server.close()
            executor.shutdownNow()
        }
    }
}
