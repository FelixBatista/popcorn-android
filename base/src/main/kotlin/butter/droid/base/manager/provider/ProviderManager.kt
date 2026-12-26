// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.manager.provider

import androidx.annotation.IntDef
import androidx.annotation.MainThread
import butter.droid.base.providers.media.MediaProvider
import butter.droid.base.providers.subs.SubsProvider

/** Selects the active catalog and notifies screens when it changes. */
class ProviderManager(
    private val movieProvider: MediaProvider?,
    private val showProvider: MediaProvider?,
    private val animeProvider: MediaProvider?,
) {
    private val listeners = mutableListOf<OnProviderChangeListener>()
    private var selectedType = when {
        movieProvider != null -> PROVIDER_TYPE_MOVIE
        showProvider != null -> PROVIDER_TYPE_SHOW
        animeProvider != null -> PROVIDER_TYPE_ANIME
        else -> error("At least one media provider is required")
    }

    @get:ProviderType
    val currentMediaProviderType: Int get() = selectedType
    val currentMediaProvider: MediaProvider get() = checkNotNull(getMediaProvider(selectedType))
    val currentSubsProvider: SubsProvider? get() = currentMediaProvider.getSubsProvider()

    @MainThread
    fun setCurrentProviderType(@ProviderType providerType: Int) {
        check(getMediaProvider(providerType) != null) { "No provider for type $providerType" }
        if (selectedType == providerType) return
        selectedType = providerType
        listeners.toList().forEach { it.onProviderChanged(providerType) }
    }

    fun getMediaProvider(@ProviderType providerType: Int): MediaProvider? = when (providerType) {
        PROVIDER_TYPE_MOVIE -> movieProvider
        PROVIDER_TYPE_SHOW -> showProvider
        PROVIDER_TYPE_ANIME -> animeProvider
        else -> null
    }

    fun hasProvider(@ProviderType providerType: Int) = getMediaProvider(providerType) != null

    @MainThread fun addProviderListener(listener: OnProviderChangeListener) {
        if (listener !in listeners) listeners.add(listener)
    }

    @MainThread fun removeProviderListener(listener: OnProviderChangeListener) { listeners.remove(listener) }
    fun hasCurrentSubsProvider() = currentMediaProvider.hasSubsProvider()

    @IntDef(PROVIDER_TYPE_MOVIE, PROVIDER_TYPE_SHOW, PROVIDER_TYPE_ANIME)
    @Retention(AnnotationRetention.SOURCE)
    annotation class ProviderType

    interface OnProviderChangeListener {
        @MainThread fun onProviderChanged(@ProviderType provider: Int)
    }

    companion object {
        const val PROVIDER_TYPE_MOVIE = 0
        const val PROVIDER_TYPE_SHOW = 1
        const val PROVIDER_TYPE_ANIME = 2
    }
}
