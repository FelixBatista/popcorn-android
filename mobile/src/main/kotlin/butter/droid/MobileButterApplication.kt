// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid

import android.content.Intent
import butter.droid.activities.StreamLoadingActivity
import butter.droid.base.BaseApplicationModule
import butter.droid.base.ButterApplication
import butter.droid.base.pairing.PairingRuntime

class MobileButterApplication : ButterApplication() {
    lateinit var component: ApplicationComponent
        private set

    override fun onCreate() {
        component = DaggerApplicationComponent.builder().baseApplicationModule(BaseApplicationModule(this)).build()
        component.inject(this)
        super.onCreate()
        PairingRuntime.install(this) { activity, info, show, position, paused ->
            activity.startActivity(Intent(activity, StreamLoadingActivity::class.java).apply {
                putExtra(StreamLoadingActivity.EXTRA_INFO, info)
                putExtra(PairingRuntime.HANDOFF_POSITION, position)
                putExtra(PairingRuntime.HANDOFF_PAUSED, paused)
                show?.let { putExtra(StreamLoadingActivity.EXTRA_SHOW, it.forPlayback()) }
            })
        }
    }

    companion object {
        @JvmStatic fun getAppContext() = ButterApplication.getAppContext() as MobileButterApplication
    }
}
