// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.base.library

import android.app.Activity
import android.app.AlertDialog
import android.widget.EditText
import butter.droid.base.R
import butter.droid.base.torrent.StreamInfo
import butter.droid.base.utils.LibraryStore
import java.util.concurrent.Executors

/** Actions shared by the mobile and TV detail screens. */
object LibraryActions {
    private val worker = Executors.newSingleThreadExecutor()

    /** Read or toggle the current profile's watch-later flag off the UI thread. */
    fun watchLater(activity: Activity, info: StreamInfo, toggle: Boolean = false, onResult: (Boolean?) -> Unit) {
        val context = activity.applicationContext
        val profile = LibraryStore.activeProfileId(context)
        worker.execute {
            val result = runCatching {
                synchronized(LibraryStore) {
                    if (LibraryStore.activeProfileId(context) != profile ||
                        !LibraryStore.allows(context, info.getMedia(), profile)) return@synchronized null
                    val current = LibraryStore.record(context, info)?.watchLater == true
                    if (toggle) LibraryStore.setFlags(context, info, later = !current)
                    if (toggle) !current else current
                }
            }.getOrNull()
            activity.runOnUiThread {
                if (!activity.isFinishing && !activity.isDestroyed &&
                    LibraryStore.activeProfileId(context) == profile) onResult(result)
            }
        }
    }

    fun show(activity: Activity, info: StreamInfo) {
        if (!LibraryStore.allows(activity, info.getMedia())) return
        worker.execute {
            val record = LibraryStore.record(activity, info)
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                val labels = arrayOf(
                    activity.getString(if (record?.favorite == true) R.string.plan3_unfavorite else R.string.plan3_favorite),
                    activity.getString(if (record?.watchLater == true) R.string.plan3_remove_list else R.string.plan3_add_list),
                    activity.getString(R.string.plan3_collection),
                )
                AlertDialog.Builder(activity).setTitle(R.string.plan3_library).setItems(labels) { _, index ->
                    when (index) {
                        0 -> worker.execute { LibraryStore.setFlags(activity, info, favorite = record?.favorite != true) }
                        1 -> worker.execute { LibraryStore.setFlags(activity, info, later = record?.watchLater != true) }
                        2 -> collection(activity, info)
                    }
                }.show()
            }
        }
    }

    private fun collection(activity: Activity, info: StreamInfo) {
        val collections = LibraryStore.collections(activity)
        val names = collections.keys.toList()
        val labels = names + activity.getString(R.string.plan3_new_collection)
        AlertDialog.Builder(activity).setTitle(R.string.plan3_collection).setItems(labels.toTypedArray()) { _, index ->
            if (index < names.size) {
                val name = names[index]
                val included = collections[name]?.contains(LibraryStore.key(info).storageId) == true
                worker.execute { LibraryStore.setCollection(activity, name, info, !included) }
            } else {
                val input = EditText(activity)
                AlertDialog.Builder(activity).setTitle(R.string.plan3_new_collection).setView(input)
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(android.R.string.ok) { _, _ ->
                        val name = input.text.toString()
                        worker.execute { LibraryStore.setCollection(activity, name, info, true) }
                    }.show()
            }
        }.show()
    }
}
