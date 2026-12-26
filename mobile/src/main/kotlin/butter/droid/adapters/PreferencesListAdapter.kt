// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.adapters

import android.graphics.PorterDuff
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import butter.droid.R
import butter.droid.base.content.preferences.PrefItem

class PreferencesListAdapter(
    private var items: List<PrefItem>,
    private val onItemClick: (PrefItem) -> Unit
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
    fun replaceItems(newItems: List<PrefItem>) {
        items = newItems
        notifyDataSetChanged()
    }

    fun refreshPreferences(keys: Set<String>) {
        items.forEachIndexed { index, item ->
            if (item.prefKey?.let(keys::contains) == true) notifyItemChanged(index)
        }
    }

    override fun getItemCount() = items.size
    override fun getItemViewType(position: Int) = if (items[position].isTitle) HEADER else ROW

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == HEADER) Header(inflater.inflate(R.layout.list_subheader, parent, false))
            else Row(inflater.inflate(R.layout.list_icon_twoline_item, parent, false))
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        val item = items[position]
        when (holder) {
            is Header -> holder.title.text = item.title
            is Row -> {
                holder.itemView.isClickable = item.isClickable
                holder.icon.setImageResource(item.iconResource)
                holder.icon.setColorFilter(ContextCompat.getColor(holder.itemView.context, R.color.text_color), PorterDuff.Mode.SRC_IN)
                holder.title.text = item.title
                holder.subtitle.text = item.subtitle
                val checked = item.defaultValue as? Boolean
                holder.check.visibility = if (checked != null) View.VISIBLE else View.GONE
                holder.check.isChecked = if (checked != null) item.value as Boolean else false
                holder.itemView.setOnClickListener {
                    items.getOrNull(holder.bindingAdapterPosition)?.takeIf { it.isClickable }?.let(onItemClick)
                }
                holder.itemView.isClickable = item.isClickable
            }
        }
    }

    private class Header(view: View) : RecyclerView.ViewHolder(view) { val title = view as TextView }
    private class Row(view: View) : RecyclerView.ViewHolder(view) {
        val icon: ImageView = view.findViewById(android.R.id.icon)
        val title: TextView = view.findViewById(android.R.id.text1)
        val subtitle: TextView = view.findViewById(android.R.id.text2)
        val check: CheckBox = view.findViewById(android.R.id.checkbox)
    }

    private companion object { const val HEADER = 0; const val ROW = 1 }
}
