// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.adapters

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.TextView
import butter.droid.base.adapters.models.Option

class FileArrayAdapter(context: Context, private val layout: Int, private val items: List<Option>) :
    ArrayAdapter<Option>(context, layout, items) {
    private data class Holder(val name: TextView, val description: TextView)
    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val view = convertView ?: LayoutInflater.from(context).inflate(layout, parent, false)
        val holder = view.tag as? Holder ?: Holder(view.findViewById(android.R.id.text1),
            view.findViewById(android.R.id.text2)).also { view.tag = it }
        holder.name.text = items[position].getName()
        holder.description.text = items[position].getData()
        return view
    }
}
