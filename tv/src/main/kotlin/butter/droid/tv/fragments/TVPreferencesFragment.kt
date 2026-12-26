// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.tv.fragments

import android.app.AlertDialog
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.widget.NumberPicker
import android.widget.Toast
import androidx.leanback.app.GuidedStepFragment
import androidx.leanback.widget.GuidanceStylist
import androidx.leanback.widget.GuidedAction
import butter.droid.base.content.preferences.PrefItem
import butter.droid.base.content.preferences.Prefs
import butter.droid.base.content.preferences.PreferencesHandler
import butter.droid.base.manager.updater.ButterUpdateManager
import butter.droid.base.utils.LocaleUtils
import butter.droid.base.utils.PrefUtils
import butter.droid.base.utils.StorageUtils
import butter.droid.tv.R
import butter.droid.tv.TVButterApplication
import butter.droid.tv.activities.TVRecommendationSettingsActivity
import javax.inject.Inject

@Suppress("DEPRECATION")
class TVPreferencesFragment : GuidedStepFragment(), PreferencesHandler {
    @Inject lateinit var updateManager: ButterUpdateManager
    private var prefs: List<PrefItem> = emptyList()
    private var lastSelected = 0
    private data class Selection(val position: Int, val value: String?)
    private var restoredSelection: Selection? = null

    private val preferenceListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        prefs.forEachIndexed { index, item ->
            if (item.prefKey == key ||
                (key == Prefs.SUBTITLE_SIZE_AUTO && item.prefKey == Prefs.SUBTITLE_SIZE) ||
                (key == Prefs.DEFAULT_PLAYER_NAME && item.prefKey == Prefs.DEFAULT_PLAYER)) {
                updateAction(index)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        TVButterApplication.getAppContext().component.inject(this)
        lastSelected = savedInstanceState?.getInt(SELECTED, 0) ?: 0
        super.onCreate(savedInstanceState)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        if (actions.isNotEmpty()) {
            val selected = lastSelected.takeIf { actions.getOrNull(it)?.isEnabled == true }
                ?: prefs.indexOfFirst { it.isClickable }.coerceAtLeast(0)
            setSelectedActionPosition(selected)
        }
    }

    override fun onStart() {
        super.onStart()
        activity?.let { PrefUtils.getPrefs(it).registerOnSharedPreferenceChangeListener(preferenceListener) }
    }

    override fun onStop() {
        activity?.let { PrefUtils.getPrefs(it).unregisterOnSharedPreferenceChangeListener(preferenceListener) }
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(SELECTED, lastSelected)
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
            (item.defaultValue as? Boolean)?.let {
                builder.checkSetId(GuidedAction.CHECKBOX_CHECK_SET_ID).checked(item.value as Boolean)
            }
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
        updateAction(index)
        if (view != null) setSelectedActionPosition(index)
    }

    override fun openListSelection(title: String, items: Array<String>?, mode: PreferencesHandler.SelectionMode,
                                   currentValue: Any?, lowLimit: Int, highLimit: Int,
                                   onClickListener: PreferencesHandler.OnSelectionListener) {
        // The list fragment stores its row and result in arguments. Recreate the row's
        // callback on return so selection also works after activity/process recreation.
        restoredSelection?.let { selection ->
            when (mode) {
                PreferencesHandler.SelectionMode.SIMPLE_CHOICE, PreferencesHandler.SelectionMode.ADVANCED_CHOICE ->
                    if (items != null && selection.position in items.indices) onClickListener.onSelection(selection.position, null)
                PreferencesHandler.SelectionMode.COLOR ->
                    COLORS.getOrNull(selection.position)?.let { onClickListener.onSelection(selection.position, it) }
                PreferencesHandler.SelectionMode.DIRECTORY -> onClickListener.onSelection(selection.position, selection.value)
                else -> Unit
            }
            return
        }
        val manager = fragmentManager ?: return
        val host = activity ?: return
        val current = currentValue as? Int ?: 0
        fun open(labels: Array<String>, selected: Int, returnItem: Boolean = false) {
            if (labels.isEmpty()) return
            val fragment = TVPreferencesListFragment.newInstance(title, labels, selected, lastSelected, returnItem)
            fragment.setTargetFragment(this, REQUEST_SELECTION)
            GuidedStepFragment.add(manager, fragment)
        }
        when (mode) {
            PreferencesHandler.SelectionMode.SIMPLE_CHOICE, PreferencesHandler.SelectionMode.ADVANCED_CHOICE ->
                items?.let { open(it, current) }
            PreferencesHandler.SelectionMode.NUMBER, PreferencesHandler.SelectionMode.NUMBER_SEEK -> {
                if (lowLimit < 0 || highLimit < lowLimit || highLimit.toLong() - lowLimit > 10000) return
                val row = lastSelected
                // NumberPicker keeps only a few visible values, even for a 3,001-value speed range.
                val picker = NumberPicker(host).apply {
                    maxValue = highLimit
                    minValue = lowLimit
                    wrapSelectorWheel = false
                    value = current.coerceIn(lowLimit, highLimit)
                }
                AlertDialog.Builder(host).setTitle(title).setView(picker)
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(android.R.string.ok) { _, _ ->
                        picker.clearFocus()
                        onClickListener.onSelection(0, picker.value)
                        updateAction(row)
                    }.show()
            }
            PreferencesHandler.SelectionMode.COLOR -> {
                val labels = resources.getStringArray(R.array.subtitle_colors)
                open(labels, COLORS.indexOf(current))
            }
            PreferencesHandler.SelectionMode.DIRECTORY -> {
                val paths = StorageUtils.getAllStorageLocations(host).values.map { it.absolutePath }.distinct()
                val labels = arrayOf(getString(R.string.storage_automatic)) + paths
                val selected = if (PrefUtils.contains(host, Prefs.STORAGE_LOCATION))
                    (currentValue as? String)?.let { paths.indexOf(it) + 1 } ?: 0 else 0
                open(labels, selected, returnItem = true)
            }
            PreferencesHandler.SelectionMode.NORMAL -> Unit
        }
    }

    fun onPreferenceSelected(row: Int, position: Int, value: String?) {
        val item = prefs.getOrNull(row) ?: return
        restoredSelection = Selection(position, value)
        try {
            item.onClick()
        } finally {
            restoredSelection = null
        }
        updateAction(row)
    }

    private fun updateAction(index: Int) {
        val item = prefs.getOrNull(index) ?: return
        val action = actions.getOrNull(index) ?: return
        action.description = item.subtitle
        if (item.defaultValue is Boolean) action.isChecked = item.value as Boolean
        if (view != null) notifyActionChanged(index)
    }

    override fun showMessage(message: String) {
        val host = activity ?: return
        if (message == PreferencesHandler.ABOUT) {
            AlertDialog.Builder(host).setTitle(R.string.about_app).setMessage(R.string.about_message)
                .setPositiveButton(android.R.string.ok, null).show()
        } else Toast.makeText(host, message, Toast.LENGTH_SHORT).show()
    }

    companion object {
        private const val RECOMMENDATIONS = 99999L
        private const val SELECTED = "selected"
        private const val REQUEST_SELECTION = 1
        private val COLORS = intArrayOf(Color.WHITE, Color.BLACK, Color.YELLOW, Color.RED, Color.BLUE,
            Color.MAGENTA, Color.GREEN, Color.DKGRAY, Color.LTGRAY)
    }
}
