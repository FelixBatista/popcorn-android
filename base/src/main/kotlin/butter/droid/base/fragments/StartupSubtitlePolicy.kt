// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.fragments

import butter.droid.base.providers.subs.SubsProvider
import org.popcorntime.shared.TrackLanguage

/** Resolves automatic subtitle preferences without delaying playback. */
internal object StartupSubtitlePolicy {
    data class Preference(val language: String, val allowEnglishFallback: Boolean)

    fun preference(selected: String?, default: String, profile: String?): Preference {
        val automatic = selected == null || (selected == default && selected != SubsProvider.SUBTITLE_LANGUAGE_NONE)
        val language = if (automatic) profile?.takeIf { it.isNotBlank() } ?: selected ?: default else selected!!
        return Preference(language, automatic)
    }

    fun available(preference: Preference, languages: List<String>): String? {
        if (preference.language == SubsProvider.SUBTITLE_LANGUAGE_NONE) return null
        return languages.firstOrNull { it.equals(preference.language, ignoreCase = true) }
            ?: TrackLanguage.preferred(languages, preference.language)?.let(languages::get)
            ?: if (preference.allowEnglishFallback) {
                languages.firstOrNull { it.equals("en", ignoreCase = true) }
                    ?: TrackLanguage.preferred(languages, "en")?.let(languages::get)
            } else null
    }
}
