// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.tv

import android.content.Intent
import butter.droid.base.BaseApplicationModule
import butter.droid.base.ButterApplication
import butter.droid.base.pairing.PairingRuntime
import butter.droid.base.utils.VersionUtils
import butter.droid.tv.activities.TVStreamLoadingActivity

class TVButterApplication : ButterApplication() {
    lateinit var component: ApplicationComponent
        private set

    override fun onCreate() {
        component = DaggerApplicationComponent.builder().baseApplicationModule(BaseApplicationModule(this)).build()
        component.inject(this)
        super.onCreate()
        PairingRuntime.install(this) { activity, info, show, position, paused ->
            activity.startActivity(Intent(activity, TVStreamLoadingActivity::class.java).apply {
                putExtra(TVStreamLoadingActivity.EXTRA_STREAM_INFO, info)
                putExtra(PairingRuntime.HANDOFF_POSITION, position)
                putExtra(PairingRuntime.HANDOFF_PAUSED, paused)
                show?.let { putExtra(TVStreamLoadingActivity.EXTRA_SHOW_INFO, it.forPlayback()) }
            })
        }
    }

    override fun updateAvailable(updateFile: String) {
        if (!VersionUtils.isAndroidTV()) super.updateAvailable(updateFile)
    }

    companion object {
        @JvmStatic fun getAppContext() = ButterApplication.getAppContext() as TVButterApplication
    }
}
