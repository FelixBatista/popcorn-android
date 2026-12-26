// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.providers.media.response

import android.content.Context
import butter.droid.base.content.preferences.Prefs
import butter.droid.base.providers.media.models.Media
import butter.droid.base.providers.media.response.models.common.Locale
import butter.droid.base.utils.PrefUtils
import butter.droid.base.utils.StringUtils

internal fun String?.catalogImage(): String? = this?.takeUnless {
    it.isBlank() || it.contains("images/posterholder.png")
}

internal fun formatGenres(genres: List<String>?): String =
    genres.orEmpty().joinToString(", ") { StringUtils.capWords(it) }

/** Apply the user's title, synopsis and artwork language preferences consistently. */
internal fun applyTranslation(context: Context, media: Media, locale: Locale?, setSynopsis: (String) -> Unit) {
    if (locale == null) return
    locale.getTitle()?.takeIf(String::isNotEmpty)?.let { title ->
        when (PrefUtils.get(context, Prefs.TRANSLATE_TITLE, "translated-origin")) {
            "translated-origin" -> { media.title2 = media.title; media.title = title }
            "origin-translated" -> media.title2 = title
            "translated" -> media.title = title
        }
    }
    locale.getSynopsis()?.takeIf(String::isNotEmpty)?.let {
        if (PrefUtils.get(context, Prefs.TRANSLATE_SYNOPSIS, true)) setSynopsis(it)
    }
    if (PrefUtils.get(context, Prefs.TRANSLATE_POSTER, true)) {
        locale.getPoster().catalogImage()?.let {
            media.image = it
            media.fullImage = it.replace("w500", "w1280")
        }
        locale.getFanart().catalogImage()?.let { media.headerImage = it.replace("w500", "original") }
    }
}
