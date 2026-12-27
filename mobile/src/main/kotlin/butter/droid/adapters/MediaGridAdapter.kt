// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.adapters

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import butter.droid.R
import butter.droid.base.providers.media.models.Media
import butter.droid.base.utils.LocaleUtils
import butter.droid.base.utils.PixelUtils
import com.squareup.picasso.Picasso

/** A recyclable catalog grid with a single optional loading row. */
class MediaGridAdapter(context: Context, items: ArrayList<Media>?, columns: Int, private val showFeatured: Boolean = false) :
    RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    fun interface OnItemClickListener {
        fun onItemClick(view: View, item: Media, position: Int)
    }

    private val columns = columns.coerceAtLeast(1)
    private val width = (PixelUtils.getScreenWidth(context) / this.columns).coerceAtLeast(1)
    private val height = (width / 0.677).toInt().coerceAtLeast(1)
    private val margin = PixelUtils.getPixelsFromDp(context, 4)
    private val entries = ArrayList<Media?>().apply { addAll(items.orEmpty()) }
    private var clickListener: OnItemClickListener? = null

    /** The featured row is separate from the catalog positions used by callbacks. */
    val headerCount: Int get() = if (showFeatured && entries.firstOrNull() != null) 1 else 0
    fun isHeader(position: Int) = headerCount != 0 && position == 0
    private fun entryPosition(position: Int) = position - headerCount

    val isLoading: Boolean get() = entries.isNotEmpty() && entries.last() == null

    fun setOnItemClickListener(listener: OnItemClickListener?) { clickListener = listener }

    fun setItems(items: ArrayList<Media>?) {
        entries.clear()
        entries.addAll(items.orEmpty())
        notifyDataSetChanged()
    }

    fun clearItems() {
        entries.clear()
        notifyDataSetChanged()
    }

    fun addLoading() {
        if (!isLoading) {
            entries.add(null)
            notifyItemInserted(entries.lastIndex + headerCount)
        }
    }

    fun removeLoading() {
        if (isLoading) {
            val position = entries.lastIndex
            entries.removeAt(position)
            notifyItemRemoved(position + headerCount)
        }
    }

    override fun getItemCount() = entries.size + headerCount
    override fun getItemViewType(position: Int) = when {
        isHeader(position) -> FEATURED
        entries[entryPosition(position)] == null -> LOADING
        else -> NORMAL
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            FEATURED -> FeaturedHolder(inflater.inflate(R.layout.cinema_featured, parent, false))
            LOADING -> LoadingHolder(inflater.inflate(R.layout.media_griditem_loading, parent, false))
            else -> ViewHolder(inflater.inflate(R.layout.media_griditem, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        if (holder is FeaturedHolder) {
            val item = entries.firstOrNull() ?: return
            holder.title.text = item.title.orEmpty()
            holder.meta.text = listOfNotNull(item.year, item.genre).filter(String::isNotBlank).joinToString(" • ")
            holder.meta.visibility = if (holder.meta.text.isNullOrBlank()) View.GONE else View.VISIBLE
            Picasso.get().cancelRequest(holder.image)
            holder.image.setImageDrawable(null)
            (item.headerImage?.takeIf(String::isNotBlank) ?: item.image?.takeIf(String::isNotBlank))?.let {
                Picasso.get().load(it).fit().centerCrop().into(holder.image)
            }
            return
        }
        val view = holder.itemView
        val index = entryPosition(position)
        view.layoutParams = view.layoutParams.apply { width = this@MediaGridAdapter.width; height = this@MediaGridAdapter.height }
        val top = if (index < columns) margin * 2 else margin
        val column = index % columns
        val first = if (LocaleUtils.currentLocaleIsRTL()) columns - 1 else 0
        val last = if (LocaleUtils.currentLocaleIsRTL()) 0 else columns - 1
        view.setPadding(if (column == first) margin * 2 else margin, top,
            if (column == last) margin * 2 else margin, margin)
        if (holder !is ViewHolder) return
        val item = entries[index] ?: return
        holder.title.text = item.title.orEmpty()
        holder.title2.text = item.title2?.takeIf { it.isNotBlank() && it != item.title }.orEmpty()
        holder.year.text = item.year.orEmpty()
        Picasso.get().cancelRequest(holder.coverImage)
        holder.coverImage.setImageDrawable(null)
        item.image?.takeIf { it.isNotBlank() }?.let {
            Picasso.get().load(it).resize(width, height).centerCrop().into(holder.coverImage)
        }
        holder.focusOverlay.visibility = if (view.hasFocus()) View.VISIBLE else View.INVISIBLE
    }

    override fun onViewRecycled(holder: RecyclerView.ViewHolder) {
        if (holder is FeaturedHolder) {
            Picasso.get().cancelRequest(holder.image)
            holder.image.setImageDrawable(null)
        }
        if (holder is ViewHolder) {
            Picasso.get().cancelRequest(holder.coverImage)
            holder.coverImage.setImageDrawable(null)
        }
        super.onViewRecycled(holder)
    }

    inner class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val coverImage: ImageView = view.findViewById(R.id.cover_image)
        val title: TextView = view.findViewById(R.id.title)
        val title2: TextView = view.findViewById(R.id.title2)
        val year: TextView = view.findViewById(R.id.year)
        val focusOverlay: View = view.findViewById(R.id.focus_overlay)

        init {
            coverImage.minimumHeight = height
            view.setOnFocusChangeListener { _, focused ->
                focusOverlay.visibility = if (focused) View.VISIBLE else View.INVISIBLE
            }
            view.setOnClickListener {
                val position = entryPosition(bindingAdapterPosition)
                entries.getOrNull(position)?.let { item -> clickListener?.onItemClick(it, item, position) }
            }
        }
    }

    inner class FeaturedHolder(view: View) : RecyclerView.ViewHolder(view) {
        val image: ImageView = view.findViewById(R.id.cinema_featured_image)
        val title: TextView = view.findViewById(R.id.cinema_featured_title)
        val meta: TextView = view.findViewById(R.id.cinema_featured_meta)

        init {
            view.findViewById<View>(R.id.cinema_featured_content).setOnClickListener {
                if (isHeader(bindingAdapterPosition)) entries.firstOrNull()?.let { item ->
                    clickListener?.onItemClick(view, item, 0)
                }
            }
        }
    }

    private inner class LoadingHolder(view: View) : RecyclerView.ViewHolder(view) {
        init { view.minimumHeight = height }
    }

    private companion object {
        const val NORMAL = 0
        const val LOADING = 1
        const val FEATURED = 2
    }
}
