// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.adapters

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import butter.droid.R
import butter.droid.base.providers.media.models.Genre

class GenreAdapter(context: Context, private val data: List<Genre>, selectedPos: Int) :
    RecyclerView.Adapter<GenreAdapter.ViewHolder>() {
    private val selectedColor = ContextCompat.getColor(context, R.color.selectable_focused)
    private var selected = selectedPos
    private var listener: OnItemSelectionListener? = null

    class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val text: TextView = view.findViewById(android.R.id.text1)
    }

    fun interface OnItemSelectionListener {
        fun onItemSelect(view: View, item: Genre, position: Int)
    }

    fun setOnItemSelectionListener(value: OnItemSelectionListener?) { listener = value }
    fun getItem(position: Int): Genre = data[position]
    override fun getItemCount() = data.size
    override fun getItemId(position: Int) = position.toLong()

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val holder = ViewHolder(LayoutInflater.from(parent.context).inflate(R.layout.list_singleline_item, parent, false))
        holder.itemView.setOnClickListener { view ->
            val position = holder.bindingAdapterPosition
            if (position != RecyclerView.NO_POSITION) {
                val previous = selected
                selected = position
                if (previous != position) {
                    if (previous in data.indices) notifyItemChanged(previous)
                    notifyItemChanged(position)
                }
                listener?.onItemSelect(view, getItem(position), position)
            }
        }
        return holder
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.itemView.setBackgroundColor(if (selected == position) selectedColor else android.graphics.Color.TRANSPARENT)
        holder.text.setText(getItem(position).labelId)
    }
}
