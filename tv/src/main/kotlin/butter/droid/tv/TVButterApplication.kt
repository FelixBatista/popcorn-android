// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.tv

import butter.droid.base.BaseApplicationModule
import butter.droid.base.ButterApplication
import butter.droid.base.utils.VersionUtils

class TVButterApplication : ButterApplication() {
    lateinit var component: ApplicationComponent
        private set

    override fun onCreate() {
        component = DaggerApplicationComponent.builder().baseApplicationModule(BaseApplicationModule(this)).build()
        component.inject(this)
        super.onCreate()
    }

    override fun updateAvailable(updateFile: String) {
        if (!VersionUtils.isAndroidTV()) super.updateAvailable(updateFile)
    }

    companion object {
        @JvmStatic fun getAppContext() = ButterApplication.getAppContext() as TVButterApplication
    }
}
