// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.pairing

import org.junit.Assert.*
import org.junit.Test

class PairingEditionTest {
    private val hash = "0123456789abcdef0123456789abcdef01234567"
    private val magnet = "magnet:?xt=urn:btih:$hash&tr=https%3A%2F%2Fprivate.example%2Fsecret"

    @Test fun identifiesTheSameTorrentAndFileWithoutSendingTheUriOrFilename() {
        val id = PairingEdition.from(magnet, "__pct_file_index:2")!!
        assertTrue(PairingEdition.valid(id))
        assertEquals(id, PairingEdition.from("magnet:?xt=urn%3Abtih%3A${hash.uppercase()}", "__pct_file_index:2"))
        assertNotEquals(id, PairingEdition.from(magnet, "__pct_file_index:3"))
        assertFalse(id.contains("secret"))
        assertFalse(id.contains("__pct_file_index"))
        assertNull(PairingEdition.from("https://example.test/secret", "file.mp4"))
        assertNull(PairingEdition.from(magnet, ""))
        assertNull(PairingEdition.from("magnet:?xt=urn:btih:bad", "file.mp4"))
        assertFalse(PairingEdition.valid("https://example.test/secret"))
    }

    @Test fun normalizesBase32InfoHashes() {
        val hex = "0000000000000000000000000000000000000000"
        val base32 = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"
        assertEquals(PairingEdition.from("magnet:?xt=urn:btih:$hex", "file"),
            PairingEdition.from("magnet:?xt=urn:btih:$base32", "file"))
    }
}
