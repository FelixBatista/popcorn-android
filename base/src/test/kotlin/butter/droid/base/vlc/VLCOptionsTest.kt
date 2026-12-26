// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.vlc

import org.junit.Assert.assertEquals
import org.junit.Test

class VLCOptionsTest {
    @Test fun passesTheSelectedPixelFormatToLibVlc() {
        for (format in listOf("RV16", "RV32", "YV12")) {
            assertEquals(listOf("--android-display-chroma", format), VLCOptions.chromaOptions(format))
        }
        assertEquals(emptyList<String>(), VLCOptions.chromaOptions(null))
        assertEquals(emptyList<String>(), VLCOptions.chromaOptions("invalid"))
    }
}
