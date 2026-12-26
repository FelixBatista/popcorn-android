// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.utils

import butter.droid.base.R
import butter.droid.base.manager.provider.ProviderManager

object ProviderUtils {
    @JvmStatic fun getProviderTitle(@ProviderManager.ProviderType type: Int): Int = when (type) {
        ProviderManager.PROVIDER_TYPE_MOVIE -> R.string.title_movies
        ProviderManager.PROVIDER_TYPE_SHOW -> R.string.title_shows
        ProviderManager.PROVIDER_TYPE_ANIME -> R.string.title_anime
        else -> error("Unknown provider type")
    }

    @JvmStatic fun getProviderIcon(@ProviderManager.ProviderType type: Int): Int = when (type) {
        ProviderManager.PROVIDER_TYPE_MOVIE -> R.drawable.ic_nav_movies
        ProviderManager.PROVIDER_TYPE_SHOW -> R.drawable.ic_nav_tv
        ProviderManager.PROVIDER_TYPE_ANIME -> R.drawable.ic_nav_anime
        else -> error("Unknown provider type")
    }
}
