// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.fragments.base

import androidx.fragment.app.Fragment
import butter.droid.activities.MediaDetailActivity
import butter.droid.base.torrent.StreamInfo

abstract class BaseDetailFragment : Fragment() {
    protected val detailActivity: MediaDetailActivity get() = requireActivity() as MediaDetailActivity
    protected val playbackListener: FragmentListener? get() = activity as? FragmentListener

    interface FragmentListener {
        fun playStream(streamInfo: StreamInfo)
    }
}
