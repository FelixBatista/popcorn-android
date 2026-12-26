// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.providers

import android.content.Context
import butter.droid.base.manager.updater.DhtManager
import butter.droid.base.providers.media.AnimeProvider
import butter.droid.base.providers.media.MoviesProvider
import butter.droid.base.providers.media.TVProvider
import butter.droid.base.providers.subs.open.OpenSubsProvider
import com.fasterxml.jackson.databind.ObjectMapper
import dagger.Module
import dagger.Provides
import okhttp3.OkHttpClient
import javax.inject.Singleton

@Module
class ProviderModule {
    @Provides @Singleton
    fun provideOpenSubsProvider(context: Context, client: OkHttpClient, mapper: ObjectMapper) =
        OpenSubsProvider(context, client, mapper)

    @Provides @Singleton
    fun provideMoviesProvider(context: Context, client: OkHttpClient, mapper: ObjectMapper,
                              dht: DhtManager, subtitles: OpenSubsProvider) =
        MoviesProvider(context, client, mapper, dht, subtitles)

    @Provides @Singleton
    fun provideTVProvider(context: Context, client: OkHttpClient, mapper: ObjectMapper,
                          dht: DhtManager, subtitles: OpenSubsProvider) =
        TVProvider(context, client, mapper, dht, subtitles)

    @Provides @Singleton
    fun provideAnimeProvider(context: Context, client: OkHttpClient, mapper: ObjectMapper,
                             dht: DhtManager, subtitles: OpenSubsProvider) =
        AnimeProvider(context, client, mapper, dht, subtitles)
}
