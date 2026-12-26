// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.fragments

import android.content.ActivityNotFoundException
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import butter.droid.R
import butter.droid.base.Constants
import butter.droid.base.utils.IntentUtils

class AboutFragment : Fragment() {
    interface OnFragmentInteractionListener

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View =
        inflater.inflate(R.layout.fragment_about, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val links = mapOf(R.id.logo_imageview to Constants.BUTTER_URL, R.id.facebook_button to Constants.FB_URL,
            R.id.git_button to Constants.GIT_URL, R.id.blog_button to Constants.BLOG_URL,
            R.id.butter_button to Constants.BUTTER_URL, R.id.discuss_button to Constants.DISCUSS_URL,
            R.id.twitter_button to Constants.TWITTER_URL)
        links.forEach { (id, url) ->
            view.findViewById<View>(id).setOnClickListener {
                try { startActivity(IntentUtils.getBrowserIntent(requireContext(), url)) }
                catch (_: ActivityNotFoundException) { }
            }
        }
    }
}
