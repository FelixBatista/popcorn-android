// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.manager

import butter.droid.base.manager.provider.ProviderManager
import butter.droid.base.providers.media.AnimeProvider
import butter.droid.base.providers.media.MoviesProvider
import butter.droid.base.providers.media.TVProvider
import dagger.Module
import dagger.Provides
import javax.inject.Singleton

@Module
class ManagerModule {
    @Provides @Singleton
    fun provideProviderManager(movies: MoviesProvider, shows: TVProvider, anime: AnimeProvider) =
        ProviderManager(movies, shows, anime)
}
