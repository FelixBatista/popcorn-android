// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.fragments

import butter.droid.base.providers.subs.SubsProvider
import org.junit.Assert.*
import org.junit.Test

class StartupSubtitlePolicyTest {
    @Test fun resolvesProfilePreferenceWhenListArrivesAfterPlaybackStarts() {
        val preference = StartupSubtitlePolicy.preference(null, "en", "pt-BR")
        assertEquals("pt-BR", preference.language)
        assertEquals("pt-BR", StartupSubtitlePolicy.available(preference, listOf("en", "pt-BR")))
        assertEquals("en", StartupSubtitlePolicy.available(preference, listOf("en")))
    }

    @Test fun respectsExplicitNoSubtitlesAndExplicitLanguage() {
        val none = StartupSubtitlePolicy.preference(SubsProvider.SUBTITLE_LANGUAGE_NONE, "en", "pt")
        assertNull(StartupSubtitlePolicy.available(none, listOf("en", "pt")))
        val explicit = StartupSubtitlePolicy.preference("es", "en", "pt")
        assertNull(StartupSubtitlePolicy.available(explicit, listOf("en")))
        assertEquals("es", StartupSubtitlePolicy.available(explicit, listOf("es", "en")))
    }

    @Test fun matchesRegionalAndUnknownExactLanguageCodes() {
        val regional = StartupSubtitlePolicy.preference(null, "en", "pt-BR")
        assertEquals("pt", StartupSubtitlePolicy.available(regional, listOf("pt", "en")))
        val explicit = StartupSubtitlePolicy.preference("nl", "en", null)
        assertEquals("nl", StartupSubtitlePolicy.available(explicit, listOf("nl")))
    }

    @Test fun missingAutomaticLanguagesDoNotBlockPlayback() {
        val preference = StartupSubtitlePolicy.preference(null, "en", null)
        assertNull(StartupSubtitlePolicy.available(preference, emptyList()))
        assertEquals("en", StartupSubtitlePolicy.available(preference, listOf("en")))
    }
}
