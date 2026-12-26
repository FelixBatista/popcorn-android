// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.adapters

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.TextView

class PlayerAdapter(context: Context, data: ArrayList<LinkedHashMap<String, String>>) : BaseAdapter() {
    private val items = data.map { it["name"].orEmpty() }
    private val inflater = LayoutInflater.from(context)
    override fun getCount() = items.size
    override fun getItem(position: Int) = items[position]
    override fun getItemId(position: Int) = position.toLong()
    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val view = convertView ?: inflater.inflate(android.R.layout.simple_list_item_1, parent, false)
        view.findViewById<TextView>(android.R.id.text1).apply { setPadding(32, 0, 0, 0); text = getItem(position) }
        return view
    }
}
