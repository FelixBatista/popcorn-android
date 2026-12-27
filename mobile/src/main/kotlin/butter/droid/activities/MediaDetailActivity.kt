// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.activities

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.Menu
import android.view.MenuItem
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RelativeLayout
import android.widget.TextView
import androidx.appcompat.widget.Toolbar
import androidx.core.util.Pair
import androidx.core.view.ViewCompat
import butter.droid.MobileButterApplication
import butter.droid.R
import butter.droid.activities.base.ButterBaseActivity
import butter.droid.base.beaming.BeamPlayerNotificationService
import butter.droid.base.content.preferences.Prefs
import butter.droid.base.providers.media.MediaProvider
import butter.droid.base.providers.media.MoviesProvider
import butter.droid.base.providers.media.TVProvider
import butter.droid.base.providers.media.models.Media
import butter.droid.base.providers.media.models.Movie
import butter.droid.base.providers.media.models.Show
import butter.droid.base.torrent.StreamInfo
import butter.droid.base.library.LibraryActions
import butter.droid.base.utils.LibraryStore
import butter.droid.base.utils.AnimUtils
import butter.droid.base.utils.NetworkUtils
import butter.droid.base.utils.PixelUtils
import butter.droid.base.utils.PrefUtils
import butter.droid.fragments.MovieDetailFragment
import butter.droid.fragments.ShowDetailFragment
import butter.droid.fragments.base.BaseDetailFragment
import butter.droid.fragments.dialog.MessageDialogFragment
import butter.droid.utils.ActionBarBackground
import butter.droid.widget.ObservableParallaxScrollView
import com.squareup.picasso.Callback
import com.squareup.picasso.Picasso
import com.google.android.material.snackbar.Snackbar
import okhttp3.Call

/** Displays catalog details with a collapsing toolbar and a shared background. */
class MediaDetailActivity : ButterBaseActivity(), BaseDetailFragment.FragmentListener {
    private var media: Media? = null
    private var catalogProfile: String? = null
    private var detailCall: Call? = null
    private var detailRequest = 0
    private var detailLoaded = false
    private var detailLoading = false
    private var detailResult: Result<Media>? = null
    private var resumed = false
    private var headerHeight = 0
    private var toolbarHeight = 0
    private var topHeight = 0
    private var transparentBar = true
    private var tablet = false
    private var toolbar: Toolbar? = null
    private var toolbarTitle: TextView? = null
    private var scroll: ObservableParallaxScrollView? = null
    private var parallaxColor: View? = null
    private var background: ImageView? = null
    private var logo: ImageView? = null
    private var subScroll: ObservableParallaxScrollView.Listener? = null

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
        MobileButterApplication.getAppContext().component.inject(this)
        super.onCreate(savedInstanceState)
        initializeLayout(R.layout.activity_mediadetail)
        catalogProfile = intent.getStringExtra(EXTRA_CATALOG_PROFILE)
        if (!isCatalogProfileCurrent()) return finish()
        val current = savedInstanceState?.getParcelable<Media>(STATE_MEDIA)
            ?: intent.getParcelableExtra<Media>(EXTRA_MEDIA) ?: return finish()
        detailLoaded = savedInstanceState?.getBoolean(STATE_DETAIL_LOADED) ?: false
        if (!LibraryStore.allows(this, current, catalogProfile ?: LibraryStore.activeProfileId(this))) return finish()
        media = current
        val bar = findViewById<Toolbar>(R.id.toolbar)
        val scroller = findViewById<ObservableParallaxScrollView>(R.id.scrollview)
        val content = findViewById<FrameLayout>(R.id.content)
        val parallax = findViewById<RelativeLayout>(R.id.parallax)
        parallaxColor = findViewById(R.id.parallax_color)
        background = findViewById(R.id.bg_image)
        logo = findViewById(R.id.logo)
        toolbar = bar
        scroll = scroller
        tablet = parallax == null
        setSupportActionBar(bar)
        setShowCasting(true)
        supportActionBar?.apply { title = "   "; setDisplayHomeAsUpEnabled(true) }
        ActionBarBackground.fadeOut(this)
        toolbarTitle = (0 until bar.childCount).map { bar.getChildAt(it) }.filterIsInstance<TextView>().firstOrNull()
        toolbarTitle?.visibility = View.INVISIBLE
        supportActionBar?.title = current.title
        scroller.setListener { y, direction -> onScroll(y, direction) }
        scroller.overScrollMode = View.OVER_SCROLL_NEVER

        if (parallax != null) {
            val height = PixelUtils.getScreenHeight(this)
            parallax.layoutParams = parallax.layoutParams.apply { this.height = height }
            topHeight = height / 3 * 2
            (content.layoutParams as LinearLayout.LayoutParams).apply { topMargin = -(height / 3) }
            content.minimumHeight = topHeight / 3
            parallaxColor?.apply {
                setBackgroundColor(androidx.core.content.ContextCompat.getColor(this@MediaDetailActivity, R.color.streaming_background))
                this.background?.alpha = 0
            }
            bar.setBackgroundColor(androidx.core.content.ContextCompat.getColor(this, R.color.streaming_background))
            bar.background?.alpha = 0
        } else {
            topHeight = PixelUtils.getScreenHeight(this) / 2
            (content.layoutParams as LinearLayout.LayoutParams).apply { topMargin = topHeight }
            content.minimumHeight = topHeight
        }

        if (savedInstanceState == null) {
            val fragment = when (current) {
                is Movie -> MovieDetailFragment.newInstance(current)
                is Show -> ShowDetailFragment.newInstance()
                else -> null
            }
            if (fragment != null) supportFragmentManager.beginTransaction().replace(R.id.content, fragment).commit()
        }
        loadBackground(current)
        if (catalogProfile != null && !detailLoaded) loadCatalogDetails()
    }

    private fun loadBackground(current: Media) {
        val url = current.headerImage?.takeIf(String::isNotBlank)
            ?: current.fullImage?.takeIf(String::isNotBlank) ?: current.image
        background?.let { image ->
            Picasso.get().load(url).fit().centerCrop().into(image, object : Callback {
                override fun onSuccess() {
                    if (!isFinishing && !isDestroyed) {
                        AnimUtils.fadeIn(image)
                        logo?.visibility = View.GONE
                    }
                }
                override fun onError(error: Exception) = Unit
            })
        }
    }

    private fun isCatalogProfileCurrent(): Boolean =
        catalogProfile == null || catalogProfile == LibraryStore.activeProfileId(this)

    private fun loadCatalogDetails() {
        val current = media ?: return
        val profile = catalogProfile ?: return
        if (profile != LibraryStore.activeProfileId(this) || detailLoading) return
        val provider = MobileButterApplication.getAppContext().component.providerManager()
            .getMediaProvider(current.getProviderType())
        val token = ++detailRequest
        detailLoading = true
        val callback = object : MediaProvider.Callback {
            private fun complete(result: Result<Media>) = runOnUiThread {
                if (token != detailRequest || isFinishing || isDestroyed || !isCatalogProfileCurrent()) return@runOnUiThread
                detailCall = null
                detailLoading = false
                detailResult = result
                applyDetailResult()
            }

            override fun onSuccess(filters: MediaProvider.Filters?, items: ArrayList<Media>?) {
                val item = items?.firstOrNull()
                if (item == null) {
                    complete(Result.failure(IllegalStateException("Invalid media details")))
                } else {
                    item.color = current.color
                    complete(Result.success(item))
                }
            }

            override fun onFailure(e: Exception?) =
                complete(Result.failure(e ?: IllegalStateException("Could not load media details")))
        }
        detailCall = when (provider) {
            is MoviesProvider -> provider.loadDetailMetadata(current, callback)
            is TVProvider -> provider.loadDetailMetadata(current, callback)
            else -> {
                callback.onFailure(IllegalStateException("Unsupported catalog"))
                null
            }
        }
    }

    private fun applyDetailResult() {
        val result = detailResult ?: return
        if (!resumed || supportFragmentManager.isStateSaved) return
        detailResult = null
        if (!isCatalogProfileCurrent()) { finish(); return }
        result.fold({ updated ->
            if (!LibraryStore.allows(this, updated, catalogProfile!!)) { finish(); return }
            val previous = media
            val movieFragment = supportFragmentManager.findFragmentById(R.id.content) as? MovieDetailFragment
            val playWhenReady = movieFragment?.isWaitingForPlay() == true
            val resolution = movieFragment?.preferredResolution()
            if (updated is Movie && previous is Movie && !previous.torrents.isNullOrEmpty()) {
                updated.torrents = previous.torrents
            }
            media = updated
            detailLoaded = true
            val fragment = when (updated) {
                is Movie -> MovieDetailFragment.newInstance(updated, playWhenReady, resolution)
                is Show -> ShowDetailFragment.newInstance()
                else -> return@fold
            }
            supportFragmentManager.beginTransaction().replace(R.id.content, fragment).commit()
            loadBackground(updated)
        }, {
            Snackbar.make(findViewById(R.id.content), R.string.unknown_error, Snackbar.LENGTH_LONG)
                .setAction(R.string.mobile_stream_retry_details) { loadCatalogDetails() }.show()
        })
    }

    override fun onPostResume() {
        super.onPostResume()
        resumed = true
        applyDetailResult()
    }

    override fun onPause() {
        resumed = false
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putParcelable(STATE_MEDIA, media)
        outState.putBoolean(STATE_DETAIL_LOADED, detailLoaded)
        super.onSaveInstanceState(outState)
    }

    override fun onResume() {
        super.onResume()
        if (!isCatalogProfileCurrent() || !LibraryStore.allows(this, media)) { finish(); return }
        supportInvalidateOptionsMenu()
        mService?.stopEphemeralStreaming()
        BeamPlayerNotificationService.cancelNotification()
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        super.onCreateOptionsMenu(menu)
        menu.add(Menu.NONE, MENU_LIBRARY, Menu.NONE, R.string.plan3_library)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == MENU_LIBRARY) {
            media?.let { LibraryActions.show(this, StreamInfo(it, null, null, null)) }
            return true
        }
        return super.onOptionsItemSelected(item)
    }

    override fun playStream(streamInfo: StreamInfo) = playStream(streamInfo, null)

    fun playEpisodeStream(streamInfo: StreamInfo, show: Show) = playStream(streamInfo, show)

    private fun playStream(streamInfo: StreamInfo, show: Show?) {
        if (!LibraryStore.allows(this, streamInfo.getMedia())) return
        if (PrefUtils.get(this, Prefs.WIFI_ONLY, true) && !NetworkUtils.isWifiConnected(this) &&
            !NetworkUtils.isEthernetConnected(this) && NetworkUtils.isNetworkConnected(this)) {
            @Suppress("DEPRECATION")
            MessageDialogFragment.show(fragmentManager, R.string.wifi_only, R.string.wifi_only_message)
            return
        }
        mService?.showDownloadNotification()
        scroll?.smoothScrollTo(0, 0)
        val image = background
        if (show != null) {
            StreamLoadingActivity.startEpisode(this, streamInfo, show)
        } else if (image != null) {
            val name = ViewCompat.getTransitionName(image) ?: "hero"
            StreamLoadingActivity.startActivity(this, streamInfo, Pair.create(image as View, name))
        } else StreamLoadingActivity.startActivity(this, streamInfo)
    }

    fun getDetailShow(): Show? = media as? Show

    fun setSubScrollListener(listener: ObservableParallaxScrollView.Listener?) { subScroll = listener }
    fun getHeaderHeight() = headerHeight

    private fun onScroll(scrollY: Int, direction: ObservableParallaxScrollView.Direction) {
        val bar = toolbar ?: return
        if (toolbarHeight == 0) {
            toolbarHeight = bar.height
            headerHeight = (topHeight - toolbarHeight).coerceAtLeast(0)
        }
        if (!tablet && scrollY > 0) {
            if (scrollY < headerHeight) {
                val alpha = kotlin.math.ceil(255.0 * scrollY / headerHeight).toInt().coerceIn(0, 255)
                parallaxColor?.background?.alpha = alpha
                bar.background?.alpha = 0
                toolbarTitle?.let(AnimUtils::fadeOut)
            } else {
                bar.background?.alpha = 255
                parallaxColor?.background?.alpha = 255
                toolbarTitle?.let(AnimUtils::fadeIn)
            }
        } else if (tablet) {
            if (topHeight - scrollY < 0 && transparentBar) {
                transparentBar = false
                media?.let { ActionBarBackground.changeColor(this, it.color, true) }
            } else if (topHeight - scrollY >= 0 && !transparentBar) {
                transparentBar = true
                ActionBarBackground.fadeOut(this)
            }
        }
        subScroll?.onScroll(scrollY, direction)
    }

    override fun onDestroy() {
        detailRequest++
        detailCall?.cancel()
        detailCall = null
        background?.let { Picasso.get().cancelRequest(it) }
        scroll?.setListener(null)
        subScroll = null
        super.onDestroy()
    }

    companion object {
        private const val MENU_LIBRARY = 0x7301
        private const val EXTRA_MEDIA = "media"
        private const val EXTRA_CATALOG_PROFILE = "catalog_profile"
        private const val STATE_MEDIA = "state_media"
        private const val STATE_DETAIL_LOADED = "state_detail_loaded"
        @JvmStatic fun openCatalogItem(context: Context, media: Media, profile: String) {
            if (profile != LibraryStore.activeProfileId(context) || !LibraryStore.allows(context, media, profile)) return
            context.startActivity(Intent(context, MediaDetailActivity::class.java)
                .putExtra(EXTRA_MEDIA, media).putExtra(EXTRA_CATALOG_PROFILE, profile))
        }
        @JvmStatic fun startActivity(context: Context, media: Media?) {
            if (media != null) context.startActivity(Intent(context, MediaDetailActivity::class.java).putExtra(EXTRA_MEDIA, media))
        }
    }
}
