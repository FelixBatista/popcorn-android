// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.activities

import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.EditText
import androidx.appcompat.widget.Toolbar
import androidx.core.content.ContextCompat
import androidx.drawerlayout.widget.DrawerLayout
import androidx.fragment.app.FragmentManager
import androidx.viewpager.widget.ViewPager
import butter.droid.BuildConfig
import butter.droid.MobileButterApplication
import butter.droid.R
import butter.droid.activities.base.ButterBaseActivity
import butter.droid.base.beaming.BeamManager
import butter.droid.base.beaming.BeamPlayerNotificationService
import butter.droid.base.content.preferences.Prefs
import butter.droid.base.manager.provider.ProviderManager
import butter.droid.base.manager.youtube.YouTubeManager
import butter.droid.base.library.LibraryActivity
import butter.droid.base.providers.media.AnimeProvider
import butter.droid.base.providers.media.models.Movie
import butter.droid.base.torrent.StreamInfo
import butter.droid.base.torrent.TorrentSourceResolver
import butter.droid.base.utils.PrefUtils
import butter.droid.base.utils.LibraryStore
import butter.droid.base.utils.reportUsableFrame
import butter.droid.base.utils.ProviderUtils
import butter.droid.base.vpn.VPNManager
import butter.droid.fragments.MediaContainerFragment
import butter.droid.fragments.NavigationDrawerFragment
import butter.droid.utils.ToolbarUtils
import butter.droid.widget.ScrimInsetsFrameLayout
import com.google.android.material.tabs.TabLayout
import javax.inject.Inject

/** Hosts catalog navigation, tabs, and the active playback shortcut. */
class MainActivity : ButterBaseActivity(), ProviderManager.OnProviderChangeListener {
    @set:Inject lateinit var providers: ProviderManager
    @set:Inject lateinit var youtube: YouTubeManager
    private var tabs: TabLayout? = null
    private var drawer: NavigationDrawerFragment? = null

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        MobileButterApplication.getAppContext().component.inject(this)
        super.onCreate(savedInstanceState)
        initializeLayout(R.layout.activity_main)
        if (!PrefUtils.contains(this, TermsActivity.TERMS_ACCEPTED)) {
            val terms = Intent(this, TermsActivity::class.java)
            if (intent.action == Intent.ACTION_VIEW) intent.data?.let {
                terms.data = it
                terms.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(terms)
            finish()
            return
        }
        val data = intent.data
        if (intent.action == Intent.ACTION_VIEW && data != null) {
            if (!LibraryStore.allows(this, null)) { finish(); return }
            TorrentSourceResolver.resolve(this, data) { location ->
                if (!LibraryStore.allows(this, null)) { finish(); return@resolve }
                StreamLoadingActivity.startActivity(this, StreamInfo(location))
                finish()
            }
            return
        }

        FragmentManager.enableDebugLogging(BuildConfig.DEBUG)
        val toolbar = findViewById<Toolbar>(R.id.toolbar)
        val drawerLayout = findViewById<DrawerLayout>(R.id.drawer_layout)
        val drawerContainer = findViewById<ScrimInsetsFrameLayout>(R.id.navigation_drawer_container)
        tabs = findViewById(R.id.tabs)
        setSupportActionBar(toolbar)
        setShowCasting(true)
        ToolbarUtils.updateToolbarHeight(this, toolbar)
        drawerLayout.setStatusBarBackgroundColor(ContextCompat.getColor(this, R.color.primary_dark))
        drawer = supportFragmentManager.findFragmentById(R.id.navigation_drawer_fragment) as? NavigationDrawerFragment
        drawer?.initialise(drawerContainer, drawerLayout)
        reportUsableFrame()
        if (savedInstanceState != null) return

        var provider = PrefUtils.get(this, Prefs.DEFAULT_PROVIDER, ProviderManager.PROVIDER_TYPE_MOVIE)
        if (provider == ProviderManager.PROVIDER_TYPE_ANIME && !AnimeProvider.hasConfiguredCatalog(this)) {
            provider = ProviderManager.PROVIDER_TYPE_MOVIE
            PrefUtils.save(this, Prefs.DEFAULT_PROVIDER, provider)
        }
        drawer?.selectItem(provider)
        showProvider(provider)
    }

    override fun onStart() {
        super.onStart()
        if (mVPNManager == null) mVPNManager = VPNManager.start(this)
    }

    override fun onResume() {
        super.onResume()
        if (drawer == null) return
        setTitle(ProviderUtils.getProviderTitle(providers.currentMediaProviderType))
        supportInvalidateOptionsMenu()
        drawer?.initItems()
        BeamPlayerNotificationService.cancelNotification()
        providers.addProviderListener(this)
    }

    override fun onPause() {
        providers.removeProviderListener(this)
        super.onPause()
    }

    override fun onVPNServiceReady() { drawer?.initItems() }

    override fun onVPNStatusUpdate(state: VPNManager.State?, message: String?) {
        val item = drawer?.getVPNItem() ?: return
        when (state) {
            VPNManager.State.DISCONNECTED -> { item.setSwitchValue(false); item.showProgress(false) }
            VPNManager.State.CONNECTING -> item.showProgress(true)
            VPNManager.State.CONNECTED -> { item.setSwitchValue(true); item.showProgress(false) }
            else -> Unit
        }
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        super.onCreateOptionsMenu(menu)
        menuInflater.inflate(R.menu.activity_overview, menu)
        menu.findItem(R.id.action_playertests)?.isVisible = BuildConfig.DEBUG
        menu.add(Menu.NONE, MENU_RETURN_TO_PLAYER, Menu.NONE, R.string.return_to_player).apply {
            setIcon(R.drawable.ic_av_play)
            setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
            isVisible = VideoPlayerActivity.hasActivePlayer()
        }
        menu.add(Menu.NONE, MENU_LIBRARY, Menu.NONE, R.string.plan3_library)
        menu.add(Menu.NONE, MENU_DEVICES, Menu.NONE, R.string.plan3_devices)
        return true
    }

    override fun onPrepareOptionsMenu(menu: Menu): Boolean {
        menu.findItem(MENU_RETURN_TO_PLAYER)?.isVisible = VideoPlayerActivity.hasActivePlayer()
        return super.onPrepareOptionsMenu(menu)
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean = when (item.itemId) {
        MENU_RETURN_TO_PLAYER -> VideoPlayerActivity.returnToActivePlayer(this)
        MENU_LIBRARY -> { startActivity(Intent(this, LibraryActivity::class.java)); true }
        MENU_DEVICES -> {
            startActivity(Intent().setClassName(this, "butter.droid.base.pairing.PairingActivity"))
            true
        }
        android.R.id.home -> false
        R.id.action_playertests -> { openPlayerTestDialog(); true }
        R.id.action_search -> { SearchActivity.startActivity(this); true }
        else -> super.onOptionsItemSelected(item)
    }

    override fun onProviderChanged(provider: Int) = showProvider(provider)

    fun updateTabs(container: MediaContainerFragment?, position: Int) {
        val tabLayout = tabs ?: return
        val pager: ViewPager? = container?.getViewPager()
        if (pager == null) {
            tabLayout.visibility = View.GONE
            return
        }
        tabLayout.setupWithViewPager(pager)
        tabLayout.tabGravity = TabLayout.GRAVITY_CENTER
        tabLayout.tabMode = TabLayout.MODE_SCROLLABLE
        tabLayout.visibility = View.VISIBLE
        pager.addOnPageChangeListener(TabLayout.TabLayoutOnPageChangeListener(tabLayout))
        tabLayout.addOnTabSelectedListener(TabLayout.ViewPagerOnTabSelectedListener(pager))
        tabLayout.getTabAt(0)?.select()
        mHandler.postDelayed({
            if (!isFinishing && !isDestroyed) tabLayout.getTabAt(position)?.select()
        }, 10)
    }

    private fun showProvider(provider: Int) {
        setTitle(ProviderUtils.getProviderTitle(provider))
        val fragment = MediaContainerFragment.newInstance()
        tabs?.getTabAt(0)?.select()
        supportFragmentManager.beginTransaction().replace(R.id.container, fragment).commit()
        updateTabs(fragment, fragment.currentSelection)
    }

    private fun openPlayerTestDialog() {
        val labels = resources.getStringArray(R.array.file_types)
        val locations = resources.getStringArray(R.array.files)
        AlertDialog.Builder(this).setTitle("Player Tests")
            .setNegativeButton("Cancel", null)
            .setSingleChoiceItems(labels, -1) { dialog, index ->
                dialog.dismiss()
                val location = locations.getOrNull(index) ?: return@setSingleChoiceItems
                if (location == "dialog") {
                    val input = EditText(this)
                    AlertDialog.Builder(this).setView(input).setPositiveButton("Start") { _, _ ->
                        val movie = Movie().apply { videoId = "dialogtestvideo"; title = "User input test video" }
                        startPlayerTest(movie, input.text.toString())
                    }.show()
                } else if (youtube.isYouTubeUrl(location)) {
                    TrailerPlayerActivity.startActivity(this, location, Movie().apply { title = labels[index] })
                } else {
                    startPlayerTest(Movie().apply { videoId = "bigbucksbunny"; title = labels[index] }, location)
                }
            }.show()
    }

    private fun startPlayerTest(movie: Movie, location: String) {
        val info = StreamInfo.forVideo(movie, location)
        if (BeamManager.getInstance(this).isConnected) BeamPlayerActivity.startActivity(this, info, 0)
        else VideoPlayerActivity.startActivity(this, info, 0)
    }

    private companion object {
        const val MENU_RETURN_TO_PLAYER = 0x7201
        const val MENU_LIBRARY = 0x7302
        const val MENU_DEVICES = 0x7303
    }
}
