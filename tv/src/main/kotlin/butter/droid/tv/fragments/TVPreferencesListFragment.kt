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
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val count = arguments?.getStringArray(ITEMS)?.size ?: 0
        if (count > 0) setSelectedActionPosition((arguments?.getInt(CURRENT, 0) ?: 0).coerceIn(0, count - 1))
    }

    override fun onCreateGuidance(savedInstanceState: Bundle?): GuidanceStylist.Guidance =
        GuidanceStylist.Guidance(arguments?.getString(TITLE).orEmpty().uppercase(LocaleUtils.getCurrent()),
            null, getString(R.string.app_name), null)

    override fun onCreateActions(actions: MutableList<GuidedAction>, savedInstanceState: Bundle?) {
        val args = arguments
        val current = args?.getInt(CURRENT, -1) ?: -1
        args?.getStringArray(ITEMS)?.forEachIndexed { index, item ->
            actions.add(GuidedAction.Builder().id(index.toLong()).checkSetId(GuidedAction.DEFAULT_CHECK_SET_ID)
                .checked(index == current).title(item).build())
        }
        super.onCreateActions(actions, savedInstanceState)
    }

    override fun onGuidedActionClicked(action: GuidedAction) {
        super.onGuidedActionClicked(action)
        val position = action.id.toInt()
        val args = arguments ?: return
        val items = args.getStringArray(ITEMS) ?: return
        if (position !in items.indices) return
        val value = if (args.getBoolean(RETURN_ITEM) && position > 0) items[position] else null
        (targetFragment as? TVPreferencesFragment)?.onPreferenceSelected(args.getInt(ROW), position, value)
        fragmentManager?.popBackStack()
    }

    companion object {
        private const val TITLE = "title"
        private const val ITEMS = "items"
        private const val CURRENT = "current"
        private const val ROW = "row"
        private const val RETURN_ITEM = "return_item"

        @JvmStatic fun newInstance(title: String, items: Array<String>, current: Int, row: Int, returnItem: Boolean) =
            TVPreferencesListFragment().apply {
                arguments = Bundle().apply {
                    putString(TITLE, title)
                    putStringArray(ITEMS, items)
                    putInt(CURRENT, current)
                    putInt(ROW, row)
                    putBoolean(RETURN_ITEM, returnItem)
                }
            }
    }
}
