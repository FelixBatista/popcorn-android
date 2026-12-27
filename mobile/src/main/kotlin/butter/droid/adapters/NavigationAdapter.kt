// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.adapters

import android.content.Context
import android.graphics.PorterDuff
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.Switch
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import butter.droid.R
import butter.droid.fragments.NavigationDrawerFragment.AbsNavDrawerItem

/** Binds drawer rows without retaining recycled view holders in the menu model. */
class NavigationAdapter(context: Context, private val callback: Callback, initialItems: List<AbsNavDrawerItem>) :
    RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    fun interface Callback { fun getSelectedPosition(): Int }
    fun interface OnItemClickListener {
        fun onItemClick(view: View, holder: ItemRowHolder, item: AbsNavDrawerItem, position: Int)
    }

    private val normal = ContextCompat.getColor(context, R.color.nav_drawer_deselected)
    private val selected = ContextCompat.getColor(context, R.color.cinema_text)
    private var items = initialItems.toList()
    private var listener: OnItemClickListener? = null

    fun setItems(value: List<AbsNavDrawerItem>) {
        items = value.toList()
        notifyDataSetChanged()
    }
    fun setOnItemClickListener(value: OnItemClickListener?) { listener = value }

    override fun getItemCount() = items.size
    override fun getItemViewType(position: Int) = if (items[position] is AbsNavDrawerItem.HeaderNavDrawerItem) HEADER else ITEM

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == HEADER) HeaderHolder(inflater.inflate(R.layout.nav_drawer_header, parent, false))
            else ItemRowHolder(inflater.inflate(R.layout.nav_drawer_list_item, parent, false))
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        if (holder is HeaderHolder) {
            holder.background.setBackgroundResource(R.color.primary_dark)
            holder.profile.visibility = View.VISIBLE
            holder.profile.setImageResource(R.drawable.butter_profile)
            return
        }
        holder as ItemRowHolder
        val item = items[position]
        val active = position - 1 == callback.getSelectedPosition()
        val color = if (active) selected else normal
        holder.title.setText(item.title)
        holder.title.setTextColor(color)
        holder.itemView.setBackgroundResource(if (active) R.drawable.cinema_nav_selected else R.drawable.selectable_nav_background)
        if (item.icon != 0) {
            holder.icon.setImageResource(item.icon)
            holder.icon.setColorFilter(color, PorterDuff.Mode.SRC_IN)
        } else holder.icon.setImageDrawable(null)
        val vpn = item as? AbsNavDrawerItem.VPNNavDrawerItem
        holder.checkbox.visibility = if (vpn != null && !vpn.progressVisible) View.VISIBLE else View.INVISIBLE
        holder.progressBar.visibility = if (vpn?.progressVisible == true) View.VISIBLE else View.INVISIBLE
        holder.checkbox.isChecked = vpn?.switchValue ?: false
        holder.itemView.setOnClickListener {
            val current = holder.bindingAdapterPosition
            items.getOrNull(current)?.let { entry -> listener?.onItemClick(it, holder, entry, current) }
        }
    }

    class ItemRowHolder(view: View) : RecyclerView.ViewHolder(view) {
        val icon: ImageView = view.findViewById(android.R.id.icon)
        val title: TextView = view.findViewById(android.R.id.text1)
        val checkbox: Switch = view.findViewById(android.R.id.checkbox)
        val progressBar: ProgressBar = view.findViewById(android.R.id.progress)
    }

    private class HeaderHolder(view: View) : RecyclerView.ViewHolder(view) {
        val background: ImageView = view.findViewById(R.id.bg_imageview)
        val profile: ImageView = view.findViewById(R.id.profile_imageview)
    }

    private companion object { const val HEADER = 0; const val ITEM = 1 }
}
