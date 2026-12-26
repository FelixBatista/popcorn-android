// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.pairing

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import butter.droid.base.utils.LibraryStore
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.popcorntime.shared.LibraryKey
import org.popcorntime.shared.LibraryKind

@RunWith(AndroidJUnit4::class)
class PairingAuthorizationTest {
    @Test fun revocationDisablingAndProfileChangesInvalidateAccess() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val devices = PairedDevices(context)
        val enabled = devices.enabled
        val peer = PairedDevices.Device("b".repeat(64), "Test", LibraryStore.activeProfileId(context))
        val previous = devices.find(peer.fingerprint)
        try {
            devices.save(peer)
            devices.enabled = true
            assertTrue(PairingOperations.authorized(context, peer))
            assertFalse(PairingOperations.authorized(context, peer.copy(profileId = "other-profile")))
            devices.enabled = false
            assertFalse(PairingOperations.authorized(context, peer))
            devices.enabled = true
            devices.remove(peer.fingerprint)
            assertFalse(PairingOperations.authorized(context, peer))
        } finally {
            devices.remove(peer.fingerprint)
            if (previous != null) devices.save(previous)
            devices.enabled = enabled
        }
    }

    @Test fun rejectsMismatchedAndLocalMediaIdentities() {
        assertTrue(PairingOperations.shareable(LibraryKey("catalog:0", LibraryKind.MOVIE, "tt1234567")))
        assertTrue(PairingOperations.shareable(LibraryKey("catalog:1", LibraryKind.EPISODE, "tt1234567", "tt1234567:1:2")))
        assertFalse(PairingOperations.shareable(LibraryKey("catalog:1", LibraryKind.MOVIE, "tt1234567")))
        assertFalse(PairingOperations.shareable(LibraryKey("catalog:0", LibraryKind.EPISODE, "tt1234567", "1:2")))
        assertFalse(PairingOperations.shareable(LibraryKey("local", LibraryKind.LOCAL, "/private/file")))
    }
}
