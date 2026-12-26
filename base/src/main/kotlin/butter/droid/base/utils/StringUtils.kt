// SPDX-License-Identifier: GPL-2.0-or-later
// Time formatting derived from VLC, copyright 2011-2014 VLC authors and VideoLAN.
package butter.droid.base.utils

import java.util.Locale

object StringUtils {
    @JvmStatic fun millisToString(millis: Long): String {
        val seconds = if (millis == Long.MIN_VALUE) Long.MAX_VALUE / 1000 else kotlin.math.abs(millis) / 1000
        val hours = seconds / 3600
        val minutes = seconds / 60 % 60
        val remainder = seconds % 60
        val sign = if (millis < 0) "-" else ""
        return if (hours > 0) String.format(Locale.US, "%s%d:%02d:%02d", sign, hours, minutes, remainder)
        else String.format(Locale.US, "%s%d:%02d", sign, minutes, remainder)
    }

    @JvmStatic fun uppercaseFirst(value: String): String =
        value.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString() }

    @JvmStatic fun capWords(value: String): String =
        value.split(' ').filter(String::isNotEmpty).joinToString(" ", transform = ::uppercaseFirst)

    @JvmStatic fun colorToString(color: Int): String = String.format(Locale.US, "#%06X", color and 0xffffff)
}
