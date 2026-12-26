// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid

import butter.droid.activities.AboutActivity
import butter.droid.activities.BeamPlayerActivity
import butter.droid.activities.MainActivity
import butter.droid.activities.MediaDetailActivity
import butter.droid.activities.PreferencesActivity
import butter.droid.activities.SearchActivity
import butter.droid.activities.StreamLoadingActivity
import butter.droid.activities.TermsActivity
import butter.droid.activities.TrailerPlayerActivity
import butter.droid.activities.VideoPlayerActivity
import butter.droid.base.manager.provider.ProviderManager
import butter.droid.fragments.MediaContainerFragment
import butter.droid.fragments.NavigationDrawerFragment
import butter.droid.fragments.StreamLoadingFragment
import butter.droid.fragments.VideoPlayerFragment
import butter.droid.fragments.dialog.LoadingDetailDialogFragment
import dagger.Component
import javax.inject.Singleton

@Singleton
@Component(modules = [ApplicationModule::class])
interface ApplicationComponent {
    fun inject(application: MobileButterApplication)
    fun inject(activity: MainActivity)
    fun inject(activity: TrailerPlayerActivity)
    fun inject(activity: PreferencesActivity)
    fun inject(activity: AboutActivity)
    fun inject(activity: BeamPlayerActivity)
    fun inject(activity: MediaDetailActivity)
    fun inject(activity: SearchActivity)
    fun inject(activity: StreamLoadingActivity)
    fun inject(activity: TermsActivity)
    fun inject(activity: VideoPlayerActivity)
    fun inject(fragment: NavigationDrawerFragment)
    fun inject(fragment: MediaContainerFragment)
    fun inject(fragment: LoadingDetailDialogFragment)
    fun inject(fragment: StreamLoadingFragment)
    fun inject(fragment: VideoPlayerFragment)
    fun providerManager(): ProviderManager
}
