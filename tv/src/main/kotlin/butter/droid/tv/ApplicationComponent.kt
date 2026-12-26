// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.tv

import butter.droid.base.manager.provider.ProviderManager
import butter.droid.tv.activities.TVMainActivity
import butter.droid.tv.activities.TVMediaDetailActivity
import butter.droid.tv.activities.TVMediaGridActivity
import butter.droid.tv.activities.TVPreferencesActivity
import butter.droid.tv.activities.TVSearchActivity
import butter.droid.tv.activities.TVStreamLoadingActivity
import butter.droid.tv.activities.TVTrailerPlayerActivity
import butter.droid.tv.activities.TVUpdateActivity
import butter.droid.tv.activities.TVVideoPlayerActivity
import butter.droid.tv.activities.TVWelcomeActivity
import butter.droid.tv.fragments.TVMediaGridFragment
import butter.droid.tv.fragments.TVMovieDetailsFragment
import butter.droid.tv.fragments.TVPlaybackOverlayFragment
import butter.droid.tv.fragments.TVPreferencesFragment
import butter.droid.tv.fragments.TVSearchFragment
import butter.droid.tv.fragments.TVShowDetailsFragment
import butter.droid.tv.fragments.TVStreamLoadingFragment
import butter.droid.tv.fragments.TVVideoPlayerFragment
import butter.droid.tv.service.RecommendationWorker
import dagger.Component
import javax.inject.Singleton

@Singleton
@Component(modules = [ApplicationModule::class])
interface ApplicationComponent {
    fun inject(application: TVButterApplication)
    fun inject(activity: TVMainActivity)
    fun inject(activity: TVTrailerPlayerActivity)
    fun inject(activity: TVMediaDetailActivity)
    fun inject(activity: TVMediaGridActivity)
    fun inject(activity: TVPreferencesActivity)
    fun inject(activity: TVSearchActivity)
    fun inject(activity: TVStreamLoadingActivity)
    fun inject(activity: TVUpdateActivity)
    fun inject(activity: TVVideoPlayerActivity)
    fun inject(activity: TVWelcomeActivity)
    fun inject(worker: RecommendationWorker)
    fun inject(fragment: TVShowDetailsFragment)
    fun inject(fragment: TVMovieDetailsFragment)
    fun inject(fragment: TVMediaGridFragment)
    fun inject(fragment: TVStreamLoadingFragment)
    fun inject(fragment: TVPreferencesFragment)
    fun inject(fragment: TVPlaybackOverlayFragment)
    fun inject(fragment: TVSearchFragment)
    fun inject(fragment: TVVideoPlayerFragment)
    fun providerManager(): ProviderManager
}
