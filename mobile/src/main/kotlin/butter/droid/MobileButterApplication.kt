// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid

import butter.droid.base.BaseApplicationModule
import butter.droid.base.ButterApplication

class MobileButterApplication : ButterApplication() {
    lateinit var component: ApplicationComponent
        private set

    override fun onCreate() {
        component = DaggerApplicationComponent.builder().baseApplicationModule(BaseApplicationModule(this)).build()
        component.inject(this)
        super.onCreate()
    }

    companion object {
        @JvmStatic fun getAppContext() = ButterApplication.getAppContext() as MobileButterApplication
    }
}
