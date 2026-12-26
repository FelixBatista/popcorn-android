// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.utils

import android.content.Context

/** Limits bitmap decoding to the size needed for artwork displayed by the app. */
object ArtworkSize {
    data class Size(val width: Int, val height: Int)

    fun hero(context: Context): Size {
        val metrics = context.resources.displayMetrics
        val scale = minOf(1.0, 1920.0 / metrics.widthPixels.coerceAtLeast(1),
            1080.0 / metrics.heightPixels.coerceAtLeast(1))
        return Size((metrics.widthPixels * scale).toInt().coerceAtLeast(1),
            (metrics.heightPixels * scale).toInt().coerceAtLeast(1))
    }

    fun sessionArt(context: Context): Size {
        val size = (256 * context.resources.displayMetrics.density).toInt().coerceIn(128, 512)
        return Size(size, size)
    }
}
