// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.activities

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.MenuItem
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.widget.Toolbar
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import butter.droid.R
import butter.droid.activities.base.TorrentBaseActivity
import butter.droid.adapters.DownloadAdapter
import butter.droid.base.content.preferences.DefaultPlayer
import butter.droid.base.torrent.DownloadFileProvider
import butter.droid.base.torrent.DownloadItem
import butter.droid.base.torrent.TorrentService
import butter.droid.base.utils.PlaybackResumeStore
import butter.droid.base.utils.LibraryStore
import butter.droid.utils.ToolbarUtils
import java.io.File

class DownloadsActivity : TorrentBaseActivity(), TorrentService.DownloadListener, DownloadAdapter.Callback {
    private lateinit var adapter: DownloadAdapter
    private lateinit var quality: Spinner
    private lateinit var empty: TextView
    private var downloads: List<DownloadItem> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        initializeLayout(R.layout.activity_downloads)
        val toolbar = findViewById<Toolbar>(R.id.toolbar)
        quality = findViewById(R.id.download_quality_filter)
        empty = findViewById(R.id.download_empty)
        setSupportActionBar(toolbar)
        setTitle(R.string.downloads)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        ToolbarUtils.updateToolbarHeight(this, toolbar)
        adapter = DownloadAdapter(this, this)
        findViewById<RecyclerView>(R.id.download_list).apply {
            layoutManager = LinearLayoutManager(this@DownloadsActivity)
            adapter = this@DownloadsActivity.adapter
        }
        quality.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) = applyFilter()
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = applyFilter()
        }
    }

    override fun onTorrentServiceConnected() {
        mService?.addDownloadListener(this)
        refresh()
    }

    override fun onTorrentServiceDisconnected() { mService?.removeDownloadListener(this) }

    override fun onResume() { super.onResume(); refresh() }

    override fun onStop() {
        mService?.removeDownloadListener(this)
        super.onStop()
    }

    private fun refresh() {
        val service = mService ?: return
        if (!::adapter.isInitialized) return
        downloads = service.getDownloads()
        val all = getString(R.string.stream_quality_all)
        val selected = quality.selectedItem as? String ?: all
        val qualities = (listOf(all) + downloads.mapNotNull { it.getQuality()?.takeIf(String::isNotEmpty) }).distinct()
        val current = quality.adapter
        val existing = if (current == null) emptyList() else (0 until current.count).map { current.getItem(it).toString() }
        if (existing != qualities) {
            quality.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, qualities).apply {
                setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            }
            quality.setSelection(qualities.indexOf(selected).coerceAtLeast(0))
        }
        applyFilter()
    }

    private fun applyFilter() {
        if (!::adapter.isInitialized) return
        val selected = quality.selectedItem as? String ?: getString(R.string.stream_quality_all)
        val visible = downloads.filter { selected == getString(R.string.stream_quality_all) || selected == it.getQuality() }
        adapter.setItems(visible)
        empty.visibility = if (visible.isEmpty()) View.VISIBLE else View.GONE
    }

    override fun onDownloadsChanged() = refresh()

    override fun play(item: DownloadItem) {
        val profile = LibraryStore.activeProfileId(this)
        if (!item.isAuthorizedFor(this, profile)) return
        if (item.isFinishedFileAvailable()) {
            val file = File(item.getFilePath())
            val info = item.toStreamInfo(Uri.fromFile(file).toString())
            val content = DownloadFileProvider.getUri(this, file)
            if (DefaultPlayer.hasExternalDisplay(this) || !DefaultPlayer.start(DefaultPlayer.createIntent(info, content.toString()))) {
                VideoPlayerActivity.startActivity(this, info, PlaybackResumeStore.get(this, info))
            }
        } else if (mService?.claimDownloadForPlayback(item.getId()) == true) {
            StreamLoadingActivity.startActivity(this, item.toStreamInfo(null))
        } else Toast.makeText(this, R.string.download_waiting_for_turn, Toast.LENGTH_SHORT).show()
    }

    override fun pause(item: DownloadItem) { mService?.pauseDownload(item.getId()) }
    override fun resume(item: DownloadItem) { mService?.resumeDownload(item.getId()) }
    override fun cancel(item: DownloadItem) { mService?.cancelDownload(item.getId()) }

    override fun onOptionsItemSelected(item: MenuItem): Boolean =
        if (item.itemId == android.R.id.home) { finish(); true } else super.onOptionsItemSelected(item)

    companion object {
        @JvmStatic fun getIntent(context: Context) = Intent(context, DownloadsActivity::class.java)
        @JvmStatic fun startActivity(activity: Activity): Intent = getIntent(activity).also(activity::startActivity)
    }
}
