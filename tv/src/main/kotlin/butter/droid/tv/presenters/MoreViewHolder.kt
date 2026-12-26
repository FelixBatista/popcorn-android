// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.tv.presenters

import android.view.View
import android.widget.TextView
import androidx.leanback.widget.Presenter
import butter.droid.tv.R

class MoreViewHolder(view: View) : Presenter.ViewHolder(view), View.OnFocusChangeListener {
    private val title = view.findViewById<TextView>(R.id.text)
    init { view.onFocusChangeListener = this }
    override fun onFocusChange(view: View, hasFocus: Boolean) { title.visibility = if (hasFocus) View.VISIBLE else View.GONE }
}
