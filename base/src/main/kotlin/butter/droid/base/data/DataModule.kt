// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.data

import android.content.Context
import android.content.pm.PackageManager
import com.fasterxml.jackson.databind.ObjectMapper
import com.squareup.picasso.Picasso
import dagger.Module
import dagger.Provides
import okhttp3.Cache
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit
import javax.inject.Singleton

@Module
class DataModule {
    @Provides @Singleton
    fun provideCache(context: Context): Cache = Cache(File(context.cacheDir, "http"), 10L * 1024 * 1024)

    @Suppress("DEPRECATION")
    @Provides @Singleton
    fun provideOkHttpClient(context: Context, cache: Cache): OkHttpClient = OkHttpClient.Builder()
        .addInterceptor { chain ->
            val version = try {
                context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "unknown"
            } catch (_: PackageManager.NameNotFoundException) {
                "unknown"
            }
            chain.proceed(chain.request().newBuilder()
                .header("User-Agent", "Popcorn Time Ru Android ($version)").build())
        }
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .cache(cache)
        .build()

    @Provides @Singleton fun providePicasso(context: Context): Picasso = Picasso.Builder(context).build()
    @Provides @Singleton fun provideObjectMapper(): ObjectMapper = ObjectMapper()
}
