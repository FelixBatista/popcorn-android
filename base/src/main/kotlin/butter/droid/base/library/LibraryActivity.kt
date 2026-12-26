// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.library

import android.app.Activity
import android.app.AlertDialog
import android.app.UiModeManager
import android.content.ComponentName
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import butter.droid.base.R
import butter.droid.base.providers.media.models.Movie
import butter.droid.base.providers.media.models.Show
import butter.droid.base.torrent.StreamInfo
import butter.droid.base.torrent.DownloadItem
import butter.droid.base.torrent.TorrentService
import butter.droid.base.utils.LibraryStore
import butter.droid.base.utils.WatchNextSupport
import org.popcorntime.shared.LibraryKind
import java.util.concurrent.Executors

/** Profile-aware library shared by the phone and TV applications. */
class LibraryActivity : Activity() {
    private enum class Section { CONTINUE, LIST, FAVORITES, HISTORY, WATCHED, OFFLINE, COLLECTIONS }

    private lateinit var root: LinearLayout
    private lateinit var profileButton: Button
    private lateinit var list: ListView
    private lateinit var empty: TextView
    private var section = Section.CONTINUE
    private var collection: String? = null
    private var current = emptyList<LibraryStore.Entry>()
    private var offline = emptyList<DownloadItem>()
    private var generation = 0
    private var shown = 50
    private val isTv get() = (getSystemService(UI_MODE_SERVICE) as UiModeManager).currentModeType == Configuration.UI_MODE_TYPE_TELEVISION

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        section = savedInstanceState?.getString("section")?.let { runCatching { Section.valueOf(it) }.getOrNull() }
            ?: Section.CONTINUE
        collection = savedInstanceState?.getString("collection")
        shown = savedInstanceState?.getInt("shown", 50) ?: 50
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(12))
        }
        val header = LinearLayout(this)
        profileButton = Button(this).apply { setOnClickListener { chooseProfile() } }
        header.addView(profileButton, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(Button(this).apply {
            setText(R.string.plan3_manage)
            setOnClickListener { manage() }
        })
        root.addView(header)
        val tabs = LinearLayout(this)
        Section.entries.forEach { item ->
            tabs.addView(Button(this).apply {
                text = label(item)
                setOnClickListener {
                    section = item
                    collection = null
                    shown = 50
                    reload()
                }
            })
        }
        root.addView(HorizontalScrollView(this).apply { addView(tabs) })
        list = ListView(this)
        empty = TextView(this).apply {
            setText(R.string.plan3_empty)
            gravity = android.view.Gravity.CENTER
        }
        root.addView(empty, LinearLayout.LayoutParams(-1, -2))
        root.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        list.setOnItemClickListener { _, _, index, _ ->
            if (section == Section.OFFLINE) {
                offline.getOrNull(index)?.let(::openOffline)
            } else if (section == Section.COLLECTIONS && collection == null) {
                collection = LibraryStore.collections(this).keys.toList().getOrNull(index)
                shown = 50
                reload()
            } else if (index == current.size) {
                shown += 50
                reload()
            } else current.getOrNull(index)?.let(::actions)
        }
        list.setOnItemLongClickListener { _, _, index, _ ->
            current.getOrNull(index)?.let { actions(it); true } ?: false
        }
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        val key = intent.getStringExtra(EXTRA_OPEN_KEY)
        if (key != null) {
            intent.removeExtra(EXTRA_OPEN_KEY)
            WORK.execute {
                val entry = LibraryStore.entries(this).firstOrNull {
                    it.record.key.storageId == key && it.record.continueWatching && !it.record.deleted
                }
                runOnUiThread {
                    if (entry != null && !isFinishing && !isDestroyed) { open(entry); finish() }
                }
            }
        }
        reload()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("section", section.name)
        outState.putString("collection", collection)
        outState.putInt("shown", shown)
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (collection != null) {
            collection = null
            reload()
        } else super.onBackPressed()
    }

    private fun reload() {
        val request = ++generation
        val selected = section
        val selectedCollection = collection
        val profile = LibraryStore.activeProfileId(this)
        profileButton.text = LibraryStore.activeProfile(this).name
        if (selected == Section.OFFLINE) {
            current = emptyList()
            offline = TorrentService.downloadSnapshot(this).filter { it.isFinishedFileAvailable() }
            display(offline.map { it.getTitle().orEmpty() })
            return
        }
        WORK.execute {
            val collections = LibraryStore.collections(this)
            val entries = LibraryStore.entries(this, profile).filter { entry ->
                val record = entry.record
                if (record.deleted) false else when (selected) {
                    Section.CONTINUE -> record.continueWatching
                    Section.LIST -> record.watchLater
                    Section.FAVORITES -> record.favorite
                    Section.HISTORY -> entry.watchedAt > 0
                    Section.WATCHED -> record.completed
                    Section.OFFLINE -> false
                    Section.COLLECTIONS -> selectedCollection != null &&
                        collections[selectedCollection]?.contains(record.key.storageId) == true
                }
            }.let { if (selected == Section.HISTORY) it.sortedByDescending { entry -> entry.watchedAt } else it }
            runOnUiThread {
                if (request != generation || isFinishing || isDestroyed || profile != LibraryStore.activeProfileId(this)) return@runOnUiThread
                if (selected == Section.COLLECTIONS && selectedCollection == null) {
                    current = emptyList()
                    display(collections.keys.toList())
                } else {
                    current = entries.take(shown)
                    val labels = current.map { entry ->
                        val record = entry.record
                        val progress = record.durationMs?.takeIf { it > 0 }?.let {
                            (record.positionMs.toDouble() * 100 / it).toInt().coerceIn(0, 100)
                        }
                        buildString {
                            append(record.title.ifBlank { record.key.titleId })
                            if (record.completed) append("  ·  ").append(getString(R.string.plan3_watched))
                            else if (progress != null && progress > 0) append("  ·  ").append(progress).append('%')
                        }
                    }.toMutableList()
                    if (entries.size > shown) labels.add(getString(R.string.plan3_more))
                    display(labels)
                }
            }
        }
    }

    private fun display(labels: List<String>) {
        empty.visibility = if (labels.isEmpty()) View.VISIBLE else View.GONE
        list.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, labels)
    }

    private fun open(entry: LibraryStore.Entry) {
        val info = entry.info ?: syntheticInfo(entry) ?: return
        if (!LibraryStore.allows(this, info.getMedia())) {
            toast(R.string.plan3_restricted)
            return
        }
        if (!info.getTorrentUrl().isNullOrEmpty() || !info.getVideoLocation().isNullOrEmpty()) {
            val component = when {
                isTv && !info.getTorrentUrl().isNullOrEmpty() -> "butter.droid.tv.activities.TVStreamLoadingActivity"
                isTv -> "butter.droid.tv.activities.TVVideoPlayerActivity"
                !info.getTorrentUrl().isNullOrEmpty() -> "butter.droid.activities.StreamLoadingActivity"
                else -> "butter.droid.activities.VideoPlayerActivity"
            }
            val extra = when (component) {
                "butter.droid.activities.StreamLoadingActivity" -> "mInfo"
                else -> "stream_info"
            }
            startActivity(Intent().setComponent(ComponentName(packageName, component)).putExtra(extra, info))
            return
        }
        val media = info.getMedia() ?: return
        val component = if (isTv) "butter.droid.tv.activities.TVMediaDetailActivity" else "butter.droid.activities.MediaDetailActivity"
        val extra = if (isTv) "item" else "media"
        startActivity(Intent().setComponent(ComponentName(packageName, component)).putExtra(extra, media))
    }

    private fun openOffline(item: DownloadItem) {
        if (!item.isAuthorizedFor(this) || !item.isFinishedFileAvailable()) {
            reload()
            return
        }
        val info = item.toStreamInfo(android.net.Uri.fromFile(java.io.File(item.getFilePath())).toString())
        if (!LibraryStore.allows(this, info.getMedia())) {
            toast(R.string.plan3_restricted)
            return
        }
        val component = if (isTv) "butter.droid.tv.activities.TVVideoPlayerActivity"
            else "butter.droid.activities.VideoPlayerActivity"
        startActivity(Intent().setComponent(ComponentName(packageName, component)).putExtra("stream_info", info))
    }

    private fun syntheticInfo(entry: LibraryStore.Entry): StreamInfo? {
        val record = entry.record
        val media = when (record.key.kind) {
            LibraryKind.MOVIE -> Movie()
            LibraryKind.SERIES, LibraryKind.EPISODE -> Show()
            LibraryKind.LOCAL -> return null
        }.apply {
            videoId = record.key.titleId
            imdbId = record.key.titleId
            title = record.title
        }
        return StreamInfo(media, null, null, null)
    }

    private fun actions(entry: LibraryStore.Entry) {
        val info = entry.info ?: syntheticInfo(entry) ?: return
        val record = entry.record
        val choices = mutableListOf(getString(R.string.plan3_open))
        choices.add(getString(if (record.favorite) R.string.plan3_unfavorite else R.string.plan3_favorite))
        choices.add(getString(if (record.watchLater) R.string.plan3_remove_list else R.string.plan3_add_list))
        choices.add(getString(R.string.plan3_collection))
        if (record.continueWatching) {
            choices.add(getString(R.string.plan3_remove_continue))
            choices.add(getString(R.string.plan3_restart))
        }
        choices.add(getString(R.string.plan3_delete))
        AlertDialog.Builder(this).setTitle(record.title).setItems(choices.toTypedArray()) { _, index ->
            when (choices[index]) {
                getString(R.string.plan3_open) -> open(entry)
                getString(R.string.plan3_favorite), getString(R.string.plan3_unfavorite) ->
                    change { LibraryStore.setFlags(this, info, favorite = !record.favorite) }
                getString(R.string.plan3_add_list), getString(R.string.plan3_remove_list) ->
                    change { LibraryStore.setFlags(this, info, later = !record.watchLater) }
                getString(R.string.plan3_collection) -> chooseCollection(info)
                getString(R.string.plan3_remove_continue) -> change { LibraryStore.removeFromContinue(this, info) }
                getString(R.string.plan3_restart) -> WORK.execute {
                    LibraryStore.removeFromContinue(this, info, true)
                    runOnUiThread { open(entry); reload() }
                }
                getString(R.string.plan3_delete) -> AlertDialog.Builder(this)
                    .setMessage(R.string.plan3_delete_confirm).setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(android.R.string.ok) { _, _ -> change { LibraryStore.deleteRecord(this, info) } }.show()
            }
        }.show()
    }

    private fun chooseCollection(info: StreamInfo) {
        val names = LibraryStore.collections(this)
        val choices = names.keys.toList() + getString(R.string.plan3_new_collection)
        AlertDialog.Builder(this).setTitle(R.string.plan3_collection).setItems(choices.toTypedArray()) { _, index ->
            if (index == names.size) {
                textPrompt(R.string.plan3_new_collection) { name -> change { LibraryStore.setCollection(this, name, info, true) } }
            } else {
                val name = choices[index]
                val included = names[name]?.contains(LibraryStore.key(info).storageId) == true
                change { LibraryStore.setCollection(this, name, info, !included) }
            }
        }.show()
    }

    private fun chooseProfile() {
        val profiles = LibraryStore.profiles(this)
        AlertDialog.Builder(this).setTitle(R.string.plan3_profiles)
            .setItems(profiles.map { it.name }.toTypedArray()) { _, index ->
                val target = profiles[index]
                if (target.id == LibraryStore.activeProfileId(this)) return@setItems
                if (LibraryStore.activeProfile(this).child) {
                    pinPrompt(R.string.plan3_pin) { pin -> changeProfile(target.id, pin) }
                } else changeProfile(target.id, null)
            }.show()
    }

    private fun changeProfile(id: String, pin: String?) {
        WORK.execute {
            val success = LibraryStore.switchProfile(this, id, pin)
            runOnUiThread {
                if (!success) toast(R.string.plan3_pin_invalid)
                collection = null
                section = Section.CONTINUE
                reload()
            }
        }
    }

    private fun manage() {
        if (!isTv) {
            showManage(false)
            return
        }
        val profile = LibraryStore.activeProfileId(this)
        WORK.execute {
            val available = WatchNextSupport.available(this)
            runOnUiThread {
                if (!isFinishing && !isDestroyed && profile == LibraryStore.activeProfileId(this)) {
                    showManage(available)
                }
            }
        }
    }

    private fun showManage(watchNextAvailable: Boolean) {
        val choices = mutableListOf(getString(R.string.plan3_profiles), getString(R.string.plan3_new_profile),
            getString(R.string.plan3_pin), getString(R.string.plan3_clear_history), getString(R.string.plan3_delete_profile))
        if (isTv) {
            choices.add(getString(when {
                LibraryStore.watchNextEnabled(this) -> R.string.plan3_disable_watch_next
                watchNextAvailable -> R.string.plan3_enable_watch_next
                else -> R.string.plan3_watch_next_unavailable
            }))
        }
        AlertDialog.Builder(this).setTitle(R.string.plan3_manage).setItems(choices.toTypedArray()) { _, index ->
            when (index) {
                0 -> chooseProfile()
                1 -> createProfile()
                2 -> setPin()
                3 -> AlertDialog.Builder(this).setMessage(R.string.plan3_clear_history)
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(android.R.string.ok) { _, _ -> change { LibraryStore.clearHistory(this) } }.show()
                4 -> deleteProfile()
                5 -> {
                    if (LibraryStore.activeProfile(this).child) return@setItems
                    if (!watchNextAvailable && !LibraryStore.watchNextEnabled(this)) {
                        toast(R.string.plan3_watch_next_unavailable)
                        return@setItems
                    }
                    LibraryStore.setWatchNextEnabled(this, !LibraryStore.watchNextEnabled(this))
                    finish()
                }
            }
        }.show()
    }

    private fun deleteProfile() {
        val profiles = LibraryStore.profiles(this).filter {
            it.id != LibraryStore.DEFAULT_PROFILE && it.id != LibraryStore.activeProfileId(this)
        }
        if (profiles.isEmpty()) { toast(R.string.plan3_empty); return }
        AlertDialog.Builder(this).setTitle(R.string.plan3_delete_profile)
            .setItems(profiles.map { it.name }.toTypedArray()) { _, index ->
                pinPrompt(R.string.plan3_pin) { pin ->
                    WORK.execute {
                        val deleted = LibraryStore.deleteProfile(this, profiles[index].id, pin)
                        runOnUiThread { if (!deleted) toast(R.string.plan3_pin_invalid); reload() }
                    }
                }
            }.show()
    }

    private fun createProfile() {
        if (LibraryStore.activeProfile(this).child) {
            toast(R.string.plan3_restricted)
            return
        }
        textPrompt(R.string.plan3_new_profile) { name ->
            AlertDialog.Builder(this).setItems(arrayOf(getString(R.string.plan3_adult), getString(R.string.plan3_child))) { _, index ->
                if (index == 0) change { LibraryStore.createProfile(this, name, false, null, null) }
                else if (!LibraryStore.hasPin(this)) {
                    toast(R.string.plan3_pin_required)
                    setPin()
                } else {
                    val ages = listOf(0, 10, 12, 14, 16, 18)
                    AlertDialog.Builder(this).setTitle(R.string.plan3_age_limit)
                        .setItems(ages.map(Int::toString).toTypedArray()) { _, age ->
                            pinPrompt(R.string.plan3_pin) { pin ->
                                WORK.execute {
                                    val result = LibraryStore.createProfile(this, name, true, ages[age], pin)
                                    runOnUiThread { if (result == null) toast(R.string.plan3_pin_invalid); reload() }
                                }
                            }
                        }.show()
                }
            }.show()
        }
    }

    private fun setPin() {
        if (LibraryStore.activeProfile(this).child && !LibraryStore.hasPin(this)) return
        fun newPin(old: String?) {
            pinPrompt(R.string.plan3_new_pin) { pin ->
                WORK.execute {
                    val success = LibraryStore.setPin(this, old, pin)
                    runOnUiThread { if (!success) toast(R.string.plan3_pin_invalid) else toast(R.string.plan3_saved) }
                }
            }
        }
        if (LibraryStore.hasPin(this)) pinPrompt(R.string.plan3_pin) { newPin(it) } else newPin(null)
    }

    private fun textPrompt(title: Int, done: (String) -> Unit) = inputPrompt(title, false, done)
    private fun pinPrompt(title: Int, done: (String) -> Unit) = inputPrompt(title, true, done)

    private fun inputPrompt(title: Int, pin: Boolean, done: (String) -> Unit) {
        val input = EditText(this).apply {
            inputType = if (pin) InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD else InputType.TYPE_CLASS_TEXT
        }
        AlertDialog.Builder(this).setTitle(title).setView(input)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ -> input.text.toString().trim().takeIf { it.isNotEmpty() }?.let(done) }.show()
    }

    private fun change(action: () -> Unit) {
        WORK.execute {
            action()
            runOnUiThread { if (!isFinishing && !isDestroyed) reload() }
        }
    }

    private fun label(section: Section): String = getString(when (section) {
        Section.CONTINUE -> R.string.plan3_continue
        Section.LIST -> R.string.plan3_list
        Section.FAVORITES -> R.string.plan3_favorites
        Section.HISTORY -> R.string.plan3_history
        Section.WATCHED -> R.string.plan3_watched
        Section.OFFLINE -> R.string.plan3_offline
        Section.COLLECTIONS -> R.string.plan3_collections
    })

    private fun toast(message: Int) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    private fun dp(value: Int) = (value * resources.displayMetrics.density + 0.5f).toInt()

    companion object {
        const val EXTRA_OPEN_KEY = "library_open_key"
        private val WORK = Executors.newSingleThreadExecutor()
    }
}
