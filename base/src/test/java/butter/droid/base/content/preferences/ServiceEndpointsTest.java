package butter.droid.base.content.preferences;

import org.junit.Test;

import static org.junit.Assert.*;

public class ServiceEndpointsTest {
    @Test public void normalizesHttpsAndAllowsDisabling() {
        assertEquals("https://example.org/api/", ServiceEndpoints.normalize("  https://example.org/api  "));
        assertEquals("https://example.org/", ServiceEndpoints.normalize("https://example.org/"));
        assertEquals("", ServiceEndpoints.normalize("  "));
    }

    @Test public void rejectsUnsafeOrAmbiguousEndpoints() {
        assertNull(ServiceEndpoints.normalize("http://example.org/"));
        assertNull(ServiceEndpoints.normalize("https://user:pass@example.org/"));
        assertNull(ServiceEndpoints.normalize("https://example.org/?token=abc"));
        assertNull(ServiceEndpoints.normalize("https://example.org/#section"));
        assertNull(ServiceEndpoints.normalize("not a URL"));
    }
}
