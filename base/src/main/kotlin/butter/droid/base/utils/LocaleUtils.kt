// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.utils

import android.content.Context
import android.os.Build
import java.util.Locale

object LocaleUtils {
    @JvmStatic fun getCurrentAsString(): String = getCurrent().let {
        if (it.country.isEmpty()) it.language else "${it.language}-${it.country}"
    }

    @Suppress("DEPRECATION")
    @JvmStatic fun setCurrent(context: Context, locale: Locale) {
        Locale.setDefault(locale)
        val resources = context.resources
        val config = resources.configuration
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR1) config.setLocale(locale)
        else config.locale = locale
        resources.updateConfiguration(config, resources.displayMetrics)
    }

    @JvmStatic fun getCurrent(): Locale = Locale.getDefault()

    @JvmStatic fun toLocale(languageCode: String): Locale {
        val parts = languageCode.split('-', '_')
        return if (parts.size > 1) Locale(parts[0], parts[1]) else Locale(parts[0])
    }

    @JvmStatic fun currentLocaleIsRTL() = isRTL(toLocale(getCurrentAsString()))

    @JvmStatic fun isRTL(locale: Locale): Boolean {
        val first = locale.getDisplayName(locale).firstOrNull() ?: return false
        val direction = Character.getDirectionality(first)
        return direction == Character.DIRECTIONALITY_RIGHT_TO_LEFT ||
            direction == Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC
    }
}
