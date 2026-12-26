// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.tv.fragments

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.leanback.app.GuidedStepFragment
import androidx.leanback.widget.GuidanceStylist
import androidx.leanback.widget.GuidedAction
import butter.droid.base.content.preferences.PrefItem
import butter.droid.base.content.preferences.PreferencesHandler
import butter.droid.base.manager.updater.ButterUpdateManager
import butter.droid.base.utils.LocaleUtils
import butter.droid.tv.R
import butter.droid.tv.TVButterApplication
import butter.droid.tv.activities.TVRecommendationSettingsActivity
import butter.droid.tv.activities.TVUpdateActivity
import javax.inject.Inject

@Suppress("DEPRECATION")
class TVPreferencesFragment : GuidedStepFragment(), PreferencesHandler {
    @Inject lateinit var updateManager: ButterUpdateManager
    private var prefs: List<PrefItem> = emptyList()
    private var lastSelected = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        TVButterApplication.getAppContext().component.inject(this)
        super.onCreate(savedInstanceState)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        setSelectedActionPosition(0)
    }

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        super.onActivityCreated(savedInstanceState)
        updateManager.setListener { if (isAdded && activity != null) TVUpdateActivity.startActivity(checkNotNull(activity)) }
    }

    override fun onCreateGuidance(savedInstanceState: Bundle?): GuidanceStylist.Guidance =
        GuidanceStylist.Guidance(getString(R.string.preferences), null, getString(R.string.app_name), null)

    override fun onCreateActions(actions: MutableList<GuidedAction>, savedInstanceState: Bundle?) {
        val host = activity ?: return
        prefs = PreferencesHandler.ItemsGenerator.generate(host, this, updateManager, true)
        prefs.forEachIndexed { index, item -> actions.add(action(index, item)) }
        actions.add(GuidedAction.Builder().id(RECOMMENDATIONS)
            .title(getString(R.string.tv_recommendations_title))
            .description(getString(R.string.tv_recommendations_summary)).hasNext(true).build())
        super.onCreateActions(actions, savedInstanceState)
    }

    private fun action(index: Int, item: PrefItem): GuidedAction {
        val builder = GuidedAction.Builder().id(index.toLong()).hasNext(item.hasNext())
            .enabled(item.isClickable).infoOnly(item.isTitle || !item.isClickable)
            .title(if (item.isTitle) item.title.uppercase(LocaleUtils.getCurrent()) else item.title)
        if (!item.isTitle) {
            builder.description(item.subtitle)
            (item.defaultValue as? Boolean)?.let { builder.checked(item.value as Boolean) }
        }
        return builder.build()
    }

    override fun onGuidedActionClicked(action: GuidedAction) {
        super.onGuidedActionClicked(action)
        if (action.id == RECOMMENDATIONS) {
            activity?.let { startActivity(Intent(it, TVRecommendationSettingsActivity::class.java)) }
            return
        }
        val index = action.id.toInt()
        val item = prefs.getOrNull(index) ?: return
        lastSelected = index
        item.onClick()
        setSelectedActionPosition(index)
    }

    override fun openListSelection(title: String, items: Array<String>?, mode: PreferencesHandler.SelectionMode,
                                   currentValue: Any?, lowLimit: Int, highLimit: Int,
                                   onClickListener: PreferencesHandler.OnSelectionListener) {
        val manager = fragmentManager ?: return
        val current = currentValue as? Int ?: 0
        fun open(labels: Array<String>, selected: Int, choose: (Int) -> Unit) {
            val fragment = TVPreferencesListFragment.newInstance(title, labels, selected) { index ->
                if (index in labels.indices) { choose(index); updateAction() }
            }
            GuidedStepFragment.add(manager, fragment)
        }
        when (mode) {
            PreferencesHandler.SelectionMode.SIMPLE_CHOICE, PreferencesHandler.SelectionMode.ADVANCED_CHOICE ->
                items?.let { open(it, current) { index -> onClickListener.onSelection(index, null) } }
            PreferencesHandler.SelectionMode.NUMBER, PreferencesHandler.SelectionMode.NUMBER_SEEK -> {
                if (highLimit < lowLimit || highLimit.toLong() - lowLimit > 10000) return
                val labels = Array(highLimit - lowLimit + 1) { (it + lowLimit).toString() }
                open(labels, current - lowLimit) { index ->
                    onClickListener.onSelection(0, index + lowLimit)
                }
            }
            PreferencesHandler.SelectionMode.COLOR -> {
                val labels = resources.getStringArray(R.array.subtitle_colors)
                val colors = arrayOf(Color.WHITE, Color.BLACK, Color.YELLOW, Color.RED, Color.BLUE,
                    Color.MAGENTA, Color.GREEN, Color.DKGRAY, Color.LTGRAY)
                open(labels, colors.indexOf(current)) { index -> colors.getOrNull(index)?.let { onClickListener.onSelection(index, it) } }
            }
            PreferencesHandler.SelectionMode.DIRECTORY -> Unit
            PreferencesHandler.SelectionMode.NORMAL -> Unit
        }
    }

    private fun updateAction() {
        val item = prefs.getOrNull(lastSelected) ?: return
        val updated = actions.toMutableList()
        if (lastSelected in updated.indices) {
            updated[lastSelected] = action(lastSelected, item)
            setActions(updated)
            setSelectedActionPosition(lastSelected)
        }
    }

    override fun showMessage(message: String) {
        if (message != PreferencesHandler.ABOUT)
            activity?.let { Toast.makeText(it, R.string.restart_effect, Toast.LENGTH_SHORT).show() }
    }

    companion object { private const val RECOMMENDATIONS = 99999L }
}
