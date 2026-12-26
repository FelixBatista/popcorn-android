// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.torrent

import android.content.Context
import androidx.core.content.ContextCompat
import butter.droid.base.R

enum class TorrentHealth(private val image: Int, private val label: Int) {
    EXCELLENT(R.drawable.ic_health_excellent, R.string.health_excellent),
    GOOD(R.drawable.ic_health_good, R.string.health_good),
    MEDIUM(R.drawable.ic_health_medium, R.string.health_medium),
    BAD(R.drawable.ic_health_bad, R.string.health_bad),
    UNKNOWN(R.drawable.ic_health_unknown, R.string.health_unknown);

    fun getImageResource() = image
    fun getStringResource() = label
    fun getImageDrawable(context: Context) = ContextCompat.getDrawable(context, image)

    companion object {
        @JvmStatic fun calculate(seeds: Int, peers: Int): TorrentHealth {
            val ratio = if (peers > 0) seeds / peers else seeds
            val normalizedRatio = (ratio / 5.0 * 100).coerceIn(0.0, 100.0)
            val normalizedSeeds = (seeds / 30 * 100).coerceIn(0, 100)
            val score = ((normalizedRatio * 0.6 + normalizedSeeds * 0.4) * 3 / 100).toInt()
            return when (score) {
                0 -> BAD
                1 -> MEDIUM
                2 -> GOOD
                3 -> EXCELLENT
                else -> UNKNOWN
            }
        }
    }
}
