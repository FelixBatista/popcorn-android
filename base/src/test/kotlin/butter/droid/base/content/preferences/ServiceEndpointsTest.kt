// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.content.preferences
import org.junit.Assert.*
import org.junit.Test

class ServiceEndpointsTest {
    @Test fun normalizesHttpsAndAllowsDisabling() {
        assertEquals("https://example.org/api/", ServiceEndpoints.normalize("  https://example.org/api  "))
        assertEquals("https://example.org/", ServiceEndpoints.normalize("https://example.org/"))
        assertEquals("", ServiceEndpoints.normalize("  "))
    }
    @Test fun rejectsUnsafeOrAmbiguousEndpoints() {
        listOf("http://example.org/", "https://user:pass@example.org/", "https://example.org/?token=abc",
            "https://example.org/#section", "not a URL").forEach { assertNull(ServiceEndpoints.normalize(it)) }
    }
}
