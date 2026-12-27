// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.ui

import android.view.View
import android.widget.Button
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import butter.droid.R
import butter.droid.base.library.LibraryActions
import butter.droid.base.providers.media.models.Media
import butter.droid.base.torrent.StreamInfo

/** Binds the shared profile-aware watch-later action to a detail screen. */
object StreamingLibraryButton {
    fun bind(owner: Fragment, root: View, media: Media) {
        val button = root.findViewById<Button>(R.id.stream_list_button)
        val activity = owner.requireActivity()
        val info = StreamInfo(media, null, null, null)
        button.visibility = View.VISIBLE
        button.isEnabled = false

        fun update(toggle: Boolean) {
            button.isEnabled = false
            LibraryActions.watchLater(activity, info, toggle) { inList ->
                if (!owner.isAdded || owner.view !== root) return@watchLater
                button.isEnabled = true
                if (inList == null) {
                    Toast.makeText(activity, R.string.unknown_error, Toast.LENGTH_SHORT).show()
                    return@watchLater
                }
                button.setText(if (inList) R.string.mobile_stream_in_list else R.string.mobile_stream_list)
                button.isSelected = inList
            }
        }

        button.setOnClickListener { update(true) }
        owner.viewLifecycleOwner.lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onResume(owner: LifecycleOwner) { update(false) }
        })
    }
}
