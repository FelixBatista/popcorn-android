// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.widget

import android.content.Context
import android.database.DataSetObserver
import android.util.AttributeSet
import android.view.View
import android.widget.Adapter
import android.widget.LinearLayout
import butter.droid.R

/** A list whose height follows its content inside a parent scroll view. */
class LinearList @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyle: Int = 0
) : LinearLayout(context, attrs, defStyle) {
    private var adapter: Adapter? = null
    private var click: View.OnClickListener? = null
    private var observing = false
    private val observer = object : DataSetObserver() {
        override fun onChanged() { render() }
        override fun onInvalidated() { removeAllViews() }
    }

    init { orientation = VERTICAL }

    fun setAdapter(value: Adapter?) {
        if (observing) adapter?.unregisterDataSetObserver(observer)
        observing = false
        adapter = value
        if (isAttachedToWindow) observeAdapter()
        render()
    }

    fun setOnItemClickListener(listener: View.OnClickListener?) { click = listener }

    private fun render() {
        val current = adapter
        val old = (0 until childCount).map { getChildAt(it) }
        removeAllViews()
        if (current == null) return
        for (index in 0 until current.count) {
            // Different adapter view types must never share a recycled view.
            val recycled = old.getOrNull(index)?.takeIf { it.getTag(R.id.list_recycled_type) == current.getItemViewType(index) }
            val child = current.getView(index, recycled, this)
            child.setTag(R.id.list_recycled_type, current.getItemViewType(index))
            child.setOnClickListener(click)
            addView(child)
        }
    }

    private fun observeAdapter() {
        if (!observing) adapter?.let { it.registerDataSetObserver(observer); observing = true }
    }

    override fun onDetachedFromWindow() {
        if (observing) adapter?.unregisterDataSetObserver(observer)
        observing = false
        super.onDetachedFromWindow()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        observeAdapter()
        render()
    }
}
