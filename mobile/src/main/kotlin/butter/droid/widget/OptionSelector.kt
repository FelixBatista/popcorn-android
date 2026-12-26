// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.widget

import android.content.Context
import android.text.TextUtils
import android.util.AttributeSet
import android.view.LayoutInflater
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.FragmentManager
import butter.droid.R
import butter.droid.base.fragments.dialog.StringArraySelectorDialogFragment

class OptionSelector @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyle: Int = 0
) : LinearLayout(context, attrs, defStyle) {
    private val textView: TextView
    private val icon: ImageView
    private var manager: FragmentManager? = null
    private var data = emptyArray<String>()
    private var defaultOption = -1
    private var title = 0
    private var listener: SelectorListener? = null

    fun interface SelectorListener { fun onSelectionChanged(position: Int, value: String) }

    init {
        LayoutInflater.from(context).inflate(R.layout.optionselector, this, true)
        textView = findViewById(android.R.id.text1)
        icon = findViewById(android.R.id.icon)
        val attributes = context.obtainStyledAttributes(attrs, R.styleable.OptionSelector, defStyle, 0)
        try {
            attributes.getString(R.styleable.OptionSelector_optionText)?.takeIf { !TextUtils.isEmpty(it) }?.let {
                textView.text = it
                contentDescription = it
            }
            icon.setImageResource(attributes.getResourceId(R.styleable.OptionSelector_optionIcon, R.mipmap.ic_launcher))
        } finally { attributes.recycle() }
        isClickable = true
        isFocusable = true
        setOnClickListener {
            val current = manager
            if (current != null) {
                StringArraySelectorDialogFragment.showSingleChoice(current, title, data, defaultOption) { dialog, position ->
                    val value = data.getOrNull(position)
                    if (value != null) {
                        listener?.onSelectionChanged(position, value)
                        defaultOption = position
                        textView.text = value
                    }
                    dialog.dismiss()
                }
            }
        }
    }

    fun setText(value: String) { textView.text = value }
    fun setText(value: Int) { textView.setText(value) }
    fun setTitle(value: Int) { title = value }
    fun setIcon(value: Int) { icon.setImageResource(value) }
    fun setListener(value: SelectorListener?) { listener = value }
    fun setFragmentManager(value: FragmentManager?) { manager = value }
    fun setData(value: Array<String>) { data = value.copyOf() }
    fun setDefault(value: Int) { defaultOption = value }
}
