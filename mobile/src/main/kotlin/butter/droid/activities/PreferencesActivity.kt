// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.activities

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.Configuration
import android.os.Bundle
import android.view.ViewGroup
import android.widget.Toast
import androidx.appcompat.widget.Toolbar
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import butter.droid.MobileButterApplication
import butter.droid.R
import butter.droid.activities.base.ButterBaseActivity
import butter.droid.adapters.PreferencesListAdapter
import butter.droid.base.content.preferences.PrefItem
import butter.droid.base.content.preferences.PreferencesHandler
import butter.droid.base.fragments.dialog.NumberPickerDialogFragment
import butter.droid.base.fragments.dialog.StringArraySelectorDialogFragment
import butter.droid.base.utils.PrefUtils
import butter.droid.base.utils.ResourceUtils
import butter.droid.base.utils.StorageUtils
import butter.droid.fragments.dialog.ColorPickerDialogFragment
import butter.droid.fragments.dialog.SeekBarDialogFragment
import butter.droid.utils.ToolbarUtils
import com.google.android.material.snackbar.Snackbar
import android.app.AlertDialog
import android.widget.EditText
import java.io.File

class PreferencesActivity : ButterBaseActivity(), SharedPreferences.OnSharedPreferenceChangeListener, PreferencesHandler {
    private var items: List<PrefItem> = emptyList()
    private lateinit var list: RecyclerView
    private lateinit var toolbar: Toolbar
    private lateinit var root: ViewGroup
    private lateinit var layout: LinearLayoutManager

    override fun onCreate(savedInstanceState: Bundle?) {
        MobileButterApplication.getAppContext().component.inject(this)
        super.onCreate(savedInstanceState)
        initializeLayout(R.layout.activity_preferences)
        toolbar = findViewById(R.id.toolbar)
        list = findViewById(R.id.recyclerView)
        root = findViewById(R.id.rootLayout)
        setSupportActionBar(toolbar)
        supportActionBar?.apply { setDisplayHomeAsUpEnabled(true); setTitle(R.string.preferences) }
        ToolbarUtils.updateToolbarHeight(this, toolbar)
        layout = LinearLayoutManager(this)
        list.layoutManager = layout
        PrefUtils.getPrefs(this).registerOnSharedPreferenceChangeListener(this)
        refresh()
    }

    private fun refresh() {
        val position = layout.findFirstVisibleItemPosition().coerceAtLeast(0)
        val offset = layout.findViewByPosition(position)?.top ?: 0
        items = PreferencesHandler.ItemsGenerator.generate(this, updateManager, false)
        list.adapter = PreferencesListAdapter(items)
        layout.scrollToPositionWithOffset(position, offset)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (::list.isInitialized) {
            refresh()
            toolbar.minimumHeight = ResourceUtils.getAttributeDimension(this, theme, R.attr.actionBarSize).toInt()
        }
    }

    override fun onSharedPreferenceChanged(preferences: SharedPreferences?, key: String?) {
        if (::list.isInitialized && items.any { it.prefKey == key }) refresh()
    }

    override fun onDestroy() {
        PrefUtils.getPrefs(this).unregisterOnSharedPreferenceChangeListener(this)
        super.onDestroy()
    }

    override fun openListSelection(title: String, items: Array<String>?, mode: PreferencesHandler.SelectionMode,
                                   currentValue: Any?, lowLimit: Int, highLimit: Int,
                                   onClickListener: PreferencesHandler.OnSelectionListener) {
        val value = currentValue as? Int ?: 0
        fun openNumber(seek: Boolean) {
            val args = Bundle().apply {
                putString("title", title)
                putInt("min_val", lowLimit)
                putInt("max_val", highLimit)
                putInt("default_val", if (seek) value / 1000 else value)
            }
            if (seek) SeekBarDialogFragment().apply {
                arguments = args
                setOnResultListener { onClickListener.onSelection(0, it) }
            }.show(supportFragmentManager, DIALOG)
            else NumberPickerDialogFragment().apply {
                arguments = args
                setOnResultListener { onClickListener.onSelection(0, it) }
            }.show(supportFragmentManager, DIALOG)
        }
        when (mode) {
            PreferencesHandler.SelectionMode.NORMAL,
            PreferencesHandler.SelectionMode.SIMPLE_CHOICE,
            PreferencesHandler.SelectionMode.ADVANCED_CHOICE -> {
                val choices = items ?: return
                val select = android.content.DialogInterface.OnClickListener { dialog, index ->
                    onClickListener.onSelection(index, null)
                    dialog.dismiss()
                }
                if (mode == PreferencesHandler.SelectionMode.NORMAL)
                    StringArraySelectorDialogFragment.show(supportFragmentManager, title, choices, value, select)
                else StringArraySelectorDialogFragment.showSingleChoice(supportFragmentManager, title, choices, value, select)
            }
            PreferencesHandler.SelectionMode.COLOR -> ColorPickerDialogFragment().apply {
                arguments = Bundle().apply {
                    putString(ColorPickerDialogFragment.TITLE, title)
                    putInt(ColorPickerDialogFragment.DEFAULT_VALUE, value)
                }
                setOnResultListener { onClickListener.onSelection(0, it) }
            }.show(supportFragmentManager, DIALOG)
            PreferencesHandler.SelectionMode.NUMBER -> openNumber(false)
            PreferencesHandler.SelectionMode.NUMBER_SEEK -> openNumber(true)
            PreferencesHandler.SelectionMode.DIRECTORY -> {
                val choices = arrayOf(getString(R.string.storage_automatic), getString(R.string.storage_choose))
                StringArraySelectorDialogFragment.show(supportFragmentManager, title, choices, -1) { dialog, index ->
                    dialog.dismiss()
                    if (index == 0) onClickListener.onSelection(0, null)
                    else chooseDirectory(onClickListener)
                }
            }
        }
    }

    private fun chooseDirectory(callback: PreferencesHandler.OnSelectionListener) {
        val roots = (StorageUtils.getAllStorageLocations(this).values + filesDir).distinct()
        val path = EditText(this).apply {
            setSingleLine()
            setText(roots.first().absolutePath)
        }
        val dialog = AlertDialog.Builder(this).setTitle(R.string.storage_choose).setView(path)
            .setNeutralButton(R.string.storage_location, null)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok, null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                AlertDialog.Builder(this).setItems(roots.map { it.absolutePath }.toTypedArray()) { _, index ->
                    path.setText(roots[index].absolutePath)
                }.show()
            }
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val directory = File(path.text.toString().trim())
                if (directory.isAbsolute && directory.isDirectory && directory.canWrite()) {
                    callback.onSelection(0, directory.absolutePath)
                    dialog.dismiss()
                } else path.error = getString(R.string.not_writable)
            }
        }
        dialog.show()
    }

    override fun showMessage(message: String) {
        if (message == PreferencesHandler.ABOUT) AboutActivity.startActivity(this)
        else Snackbar.make(root, message, Snackbar.LENGTH_SHORT).show()
    }

    companion object {
        private const val DIALOG = "pref_fragment"
        @JvmStatic fun getIntent(context: Context) = Intent(context, PreferencesActivity::class.java)
        @JvmStatic fun startActivity(activity: Activity): Intent = getIntent(activity).also(activity::startActivity)
    }
}
