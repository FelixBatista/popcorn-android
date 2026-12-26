// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.tv.fragments

import android.os.Bundle
import android.view.View
import androidx.leanback.app.GuidedStepFragment
import androidx.leanback.widget.GuidanceStylist
import androidx.leanback.widget.GuidedAction
import butter.droid.base.utils.LocaleUtils
import butter.droid.tv.R

@Suppress("DEPRECATION")
class TVPreferencesListFragment : GuidedStepFragment() {
    fun interface SelectionListener { fun onSelect(position: Int) }
    private var listener: SelectionListener? = null

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        setSelectedActionPosition(arguments?.getInt(CURRENT, 0)?.coerceAtLeast(0) ?: 0)
    }

    override fun onCreateGuidance(savedInstanceState: Bundle?): GuidanceStylist.Guidance =
        GuidanceStylist.Guidance(arguments?.getString(TITLE).orEmpty().uppercase(LocaleUtils.getCurrent()),
            null, getString(R.string.app_name), null)

    override fun onCreateActions(actions: MutableList<GuidedAction>, savedInstanceState: Bundle?) {
        val args = arguments
        val current = args?.getInt(CURRENT, -1) ?: -1
        args?.getStringArray(ITEMS)?.forEachIndexed { index, item ->
            actions.add(GuidedAction.Builder().id(index.toLong()).checked(index == current).title(item).build())
        }
        super.onCreateActions(actions, savedInstanceState)
    }

    override fun onGuidedActionClicked(action: GuidedAction) {
        super.onGuidedActionClicked(action)
        listener?.onSelect(action.id.toInt())
        fragmentManager?.popBackStack()
    }

    companion object {
        private const val TITLE = "title"
        private const val ITEMS = "items"
        private const val CURRENT = "current"
        @JvmStatic fun newInstance(title: String, items: Array<String>, current: Int, listener: SelectionListener) =
            TVPreferencesListFragment().apply {
                arguments = Bundle().apply {
                    putString(TITLE, title)
                    putStringArray(ITEMS, items)
                    putInt(CURRENT, current)
                }
                this.listener = listener
            }
    }
}
