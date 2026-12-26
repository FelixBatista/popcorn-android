// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.fragments

import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.view.LayoutInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.ActionBarDrawerToggle
import androidx.appcompat.app.AppCompatActivity
import androidx.drawerlayout.widget.DrawerLayout
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import butter.droid.MobileButterApplication
import butter.droid.R
import butter.droid.activities.DownloadsActivity
import butter.droid.activities.PreferencesActivity
import butter.droid.adapters.NavigationAdapter
import butter.droid.adapters.decorators.OneShotDividerDecorator
import butter.droid.base.content.preferences.Prefs
import butter.droid.base.manager.provider.ProviderManager
import butter.droid.base.providers.media.AnimeProvider
import butter.droid.base.utils.PrefUtils
import butter.droid.base.utils.ProviderUtils
import butter.droid.base.vpn.VPNHTChecker
import butter.droid.base.vpn.VPNManager
import butter.droid.fragments.dialog.VPNInfoDialogFragment
import javax.inject.Inject

/** Navigation drawer for catalog, downloads, settings, and optional VPN integration. */
class NavigationDrawerFragment : Fragment(), NavigationAdapter.Callback, NavigationAdapter.OnItemClickListener {
    @Inject lateinit var providers: ProviderManager
    @Inject lateinit var vpnChecker: VPNHTChecker
    private var selected = 0
    private var restored = false
    private var learned = false
    private var list: RecyclerView? = null
    private var adapter: NavigationAdapter? = null
    private var drawer: DrawerLayout? = null
    private var drawerContainer: ViewGroup? = null
    private var toggle: ActionBarDrawerToggle? = null
    private var vpnItem: AbsNavDrawerItem.VPNNavDrawerItem? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        MobileButterApplication.getAppContext().component.inject(this)
        learned = PrefUtils.get(requireContext(), Prefs.DRAWER_LEARNED, false)
        restored = savedInstanceState != null
        selected = savedInstanceState?.getInt(STATE_SELECTED_POSITION) ?: 0
        setHasOptionsMenu(true)
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View =
        (inflater.inflate(R.layout.fragment_navigation_drawer, container, false) as RecyclerView).also {
            it.layoutManager = LinearLayoutManager(requireContext())
            list = it
        }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val items = initItems()
        val navigation = NavigationAdapter(requireContext(), this, items)
        navigation.setOnItemClickListener(this)
        adapter = navigation
        list?.apply {
            addItemDecoration(OneShotDividerDecorator(requireContext(), items.size - 2))
            setHasFixedSize(true)
            this.adapter = navigation
            requestFocus()
        }
    }

    fun initItems(): List<AbsNavDrawerItem> {
        val host = context ?: return emptyList()
        val items = mutableListOf<AbsNavDrawerItem>(AbsNavDrawerItem.HeaderNavDrawerItem())
        fun provider(type: Int) = AbsNavDrawerItem.ProviderNavDrawerItem(
            ProviderUtils.getProviderTitle(type), ProviderUtils.getProviderIcon(type), type)
        items.add(provider(ProviderManager.PROVIDER_TYPE_MOVIE))
        items.add(provider(ProviderManager.PROVIDER_TYPE_SHOW))
        if (AnimeProvider.hasConfiguredCatalog(host)) items.add(provider(ProviderManager.PROVIDER_TYPE_ANIME))
        items.add(AbsNavDrawerItem.ScreenNavDrawerItem(R.string.downloads, android.R.drawable.stat_sys_download,
            DownloadsActivity.getIntent(host)))
        items.add(AbsNavDrawerItem.ScreenNavDrawerItem(R.string.preferences, R.drawable.ic_nav_settings,
            PreferencesActivity.getIntent(host)))
        vpnItem = null
        if (PrefUtils.get(host, Prefs.SHOW_VPN, true) && vpnChecker.isDownloadAvailable()) {
            vpnItem = AbsNavDrawerItem.VPNNavDrawerItem(R.string.vpn, R.drawable.ic_nav_vpn,
                VPNManager.getLatestInstance().isConnected)
            checkNotNull(vpnItem).onChanged = { adapter?.notifyDataSetChanged() }
            items.add(checkNotNull(vpnItem))
            when (VPNManager.getCurrentState()) {
                VPNManager.State.DISCONNECTED -> vpnItem?.setSwitchValue(false)
                VPNManager.State.CONNECTING -> vpnItem?.showProgress(true)
                VPNManager.State.CONNECTED -> vpnItem?.setSwitchValue(true)
            }
        }
        adapter?.setItems(items)
        return items
    }

    fun getVPNItem(): AbsNavDrawerItem.VPNNavDrawerItem? = vpnItem
    override fun getSelectedPosition() = selected

    fun initialise(navigationContainer: ViewGroup, drawerLayout: DrawerLayout) {
        drawer?.let { previous -> toggle?.let(previous::removeDrawerListener) }
        drawerContainer = navigationContainer
        drawer = drawerLayout
        (activity as? AppCompatActivity)?.supportActionBar?.apply {
            setDisplayHomeAsUpEnabled(true)
            setHomeButtonEnabled(true)
        }
        val host = requireActivity()
        val current = object : ActionBarDrawerToggle(host, drawerLayout, R.string.drawer_open, R.string.drawer_close) {
            override fun onDrawerOpened(drawerView: View) {
                super.onDrawerOpened(drawerView)
                if (isAdded && !learned) {
                    learned = true
                    PrefUtils.save(requireContext(), Prefs.DRAWER_LEARNED, true)
                }
            }
            override fun onDrawerSlide(drawerView: View, slideOffset: Float) = super.onDrawerSlide(drawerView, 0f)
        }
        toggle = current
        drawerLayout.addDrawerListener(current)
        if (!learned && !restored) drawerLayout.openDrawer(navigationContainer)
        drawerLayout.post { if (toggle === current) current.syncState() }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        toggle?.onConfigurationChanged(newConfig)
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean =
        toggle?.onOptionsItemSelected(item) == true || super.onOptionsItemSelected(item)

    override fun onItemClick(view: View, holder: NavigationAdapter.ItemRowHolder, item: AbsNavDrawerItem, position: Int) {
        when (item) {
            is AbsNavDrawerItem.HeaderNavDrawerItem -> Unit
            is AbsNavDrawerItem.ProviderNavDrawerItem -> {
                providers.setCurrentProviderType(item.providerType)
                selectItem(position - 1)
            }
            is AbsNavDrawerItem.ScreenNavDrawerItem -> {
                startActivity(item.intent)
                drawerContainer?.let { drawer?.closeDrawer(it) }
            }
            is AbsNavDrawerItem.VPNNavDrawerItem -> {
                val manager = VPNManager.getLatestInstance()
                if (manager.isVPNInstalled) {
                    if (manager.isConnected) manager.disconnect() else manager.connect()
                } else VPNInfoDialogFragment.show(childFragmentManager)
            }
        }
    }

    fun selectItem(position: Int) {
        selected = position
        drawerContainer?.let { drawer?.closeDrawer(it) }
        adapter?.notifyDataSetChanged()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_SELECTED_POSITION, selected)
    }

    override fun onDestroyView() {
        toggle?.let { drawer?.removeDrawerListener(it) }
        toggle = null
        drawer = null
        drawerContainer = null
        list?.adapter = null
        list = null
        adapter = null
        vpnItem = null
        super.onDestroyView()
    }

    sealed class AbsNavDrawerItem(val title: Int, val icon: Int) {
        class HeaderNavDrawerItem : AbsNavDrawerItem(0, 0)
        class ProviderNavDrawerItem(title: Int, icon: Int, val providerType: Int) : AbsNavDrawerItem(title, icon)
        class ScreenNavDrawerItem(title: Int, icon: Int, val intent: Intent) : AbsNavDrawerItem(title, icon)
        class VPNNavDrawerItem(title: Int, icon: Int, connected: Boolean) : AbsNavDrawerItem(title, icon) {
            var switchValue = connected
                private set
            var progressVisible = false
                private set
            internal var onChanged: (() -> Unit)? = null
            fun setSwitchValue(value: Boolean) {
                if (switchValue != value) { switchValue = value; onChanged?.invoke() }
            }
            fun showProgress(value: Boolean) {
                if (progressVisible != value) { progressVisible = value; onChanged?.invoke() }
            }
        }
    }

    companion object { private const val STATE_SELECTED_POSITION = "selected_navigation_drawer_position" }
}
