// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base

import android.content.Context
import butter.droid.base.data.DataModule
import butter.droid.base.manager.ManagerModule
import butter.droid.base.providers.ProviderModule
import dagger.Module
import dagger.Provides
import javax.inject.Singleton

@Module(includes = [DataModule::class, ManagerModule::class, ProviderModule::class])
class BaseApplicationModule(private val application: ButterApplication) {
    @Provides @Singleton fun provideContext(): Context = application
}
