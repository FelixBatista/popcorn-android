// SPDX-License-Identifier: GPL-3.0-or-later
package org.popcorntime.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DesktopArtworkTest {
    @Test fun remembersOptionalCatalogAndDetailBackdrops() {
        DesktopArtwork.remember("""{"metas":[
            {"id":"art-test-1","background":"https://example.org/one.jpg","backdrop":"https://example.org/two.jpg"},
            {"imdb_id":"art-test-2","backdrop":"https://example.org/three.jpg"}
        ]}""")
        DesktopArtwork.remember("""{"meta":{"id":"art-test-3","fanart":"https://example.org/four.jpg"}}""")
        assertEquals("https://example.org/one.jpg", DesktopArtwork.background("art-test-1"))
        assertEquals("https://example.org/three.jpg", DesktopArtwork.background("art-test-2"))
        assertEquals("https://example.org/four.jpg", DesktopArtwork.background("art-test-3"))
    }

    @Test fun ignoresMissingMalformedAndUnsafeArtwork() {
        DesktopArtwork.remember("""{"metas":[
            {"id":"art-test-http","background":"http://example.org/a.jpg"},
            {"id":"art-test-user","background":"https://user@example.org/a.jpg"},
            {"id":"art-test-invalid","background":"https://"},
            {"id":"art-test-poster","poster":"https://example.org/poster.jpg"}
        ]}""")
        DesktopArtwork.remember("not json")
        for (id in listOf("art-test-http", "art-test-user", "art-test-invalid", "art-test-poster")) {
            assertNull(DesktopArtwork.background(id))
        }
    }

    @Test fun fallsBackToAnotherValidField() {
        DesktopArtwork.remember("""{"meta":{"id":"art-test-fallback","background":"file:///tmp/a","backdrop":"https://example.org/ok.jpg"}}""")
        assertEquals("https://example.org/ok.jpg", DesktopArtwork.background("art-test-fallback"))
    }
}
