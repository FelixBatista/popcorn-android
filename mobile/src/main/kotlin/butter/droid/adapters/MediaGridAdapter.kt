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
import butter.droid.base.providers.media.models.Movie
import butter.droid.base.providers.media.models.Show
import butter.droid.base.utils.LocaleUtils
import butter.droid.base.utils.PixelUtils
import com.squareup.picasso.Picasso

/** A recyclable catalog grid with a single optional loading row. */
class MediaGridAdapter(context: Context, items: ArrayList<Media>?, columns: Int, private val featured: Boolean = false) :
    RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    fun interface OnItemClickListener {
        fun onItemClick(view: View, item: Media, position: Int)
    }

    private val columns = columns.coerceAtLeast(1)
    private val width = (PixelUtils.getScreenWidth(context) / this.columns).coerceAtLeast(1)
    private val height = (width / 0.677).toInt().coerceAtLeast(1)
    private val margin = PixelUtils.getPixelsFromDp(context, 6)
    private val entries = ArrayList<Media?>().apply { addAll(items.orEmpty()) }
    private var clickListener: OnItemClickListener? = null

    val isLoading: Boolean get() = entries.isNotEmpty() && entries.last() == null
    private val featureOffset: Int get() = if (featured && entries.firstOrNull() != null) 1 else 0
    fun isFeaturePosition(position: Int): Boolean = featureOffset == 1 && position == 0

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
            notifyItemInserted(entries.lastIndex + featureOffset)
        }
    }

    fun removeLoading() {
        if (isLoading) {
            val position = entries.lastIndex
            entries.removeAt(position)
            notifyItemRemoved(position + featureOffset)
        }
    }

    override fun getItemCount() = entries.size + featureOffset
    override fun getItemViewType(position: Int) = when {
        isFeaturePosition(position) -> FEATURE
        entries[position - featureOffset] == null -> LOADING
        else -> NORMAL
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == FEATURE) {
            FeatureHolder(inflater.inflate(R.layout.mobile_stream_feature, parent, false))
        } else if (viewType == LOADING) {
            LoadingHolder(inflater.inflate(R.layout.media_griditem_loading, parent, false))
        } else {
            ViewHolder(inflater.inflate(R.layout.media_griditem, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        if (holder is FeatureHolder) {
            val item = entries.firstOrNull() ?: return
            holder.title.text = item.title
            holder.meta.text = listOfNotNull(item.year?.takeIf(String::isNotBlank),
                item.genre?.takeIf(String::isNotBlank)).joinToString(" · ")
            val synopsis = when (item) {
                is Movie -> item.synopsis
                is Show -> item.synopsis
                else -> null
            }?.takeIf { it.isNotBlank() && it != "No synopsis available" }
            holder.synopsis.text = synopsis.orEmpty()
            holder.synopsis.visibility = if (synopsis == null) View.GONE else View.VISIBLE
            Picasso.get().cancelRequest(holder.art)
            holder.art.setImageDrawable(null)
            val image = item.headerImage?.takeIf(String::isNotBlank)
                ?: item.fullImage?.takeIf(String::isNotBlank) ?: item.image
            image?.takeIf(String::isNotBlank)?.let { Picasso.get().load(it).fit().centerCrop().into(holder.art) }
            holder.action.setOnClickListener { clickListener?.onItemClick(holder.itemView, item, 0) }
            return
        }
        val view = holder.itemView
        view.layoutParams = view.layoutParams.apply {
            width = this@MediaGridAdapter.width
            height = ViewGroup.LayoutParams.WRAP_CONTENT
        }
        val cardPosition = position - featureOffset
        val top = if (cardPosition < columns) margin * 2 else margin
        val column = cardPosition % columns
        val first = if (LocaleUtils.currentLocaleIsRTL()) columns - 1 else 0
        val last = if (LocaleUtils.currentLocaleIsRTL()) 0 else columns - 1
        val left = if (column == first) margin * 2 else margin
        val right = if (column == last) margin * 2 else margin
        view.setPadding(left, top, right, margin * 2)
        if (holder !is ViewHolder) return
        val item = entries[position - featureOffset] ?: return
        holder.title.text = item.title.orEmpty()
        holder.title2.text = item.title2?.takeIf { it.isNotBlank() && it != item.title }.orEmpty()
        holder.title2.visibility = if (holder.title2.text.isEmpty()) View.GONE else View.VISIBLE
        holder.year.text = item.year.orEmpty()
        holder.year.visibility = if (holder.year.text.isEmpty()) View.GONE else View.VISIBLE
        val posterHeight = ((width - left - right).coerceAtLeast(1) / 0.677).toInt()
        holder.poster.layoutParams = holder.poster.layoutParams.apply { height = posterHeight }
        Picasso.get().cancelRequest(holder.coverImage)
        holder.coverImage.setImageDrawable(null)
        item.image?.takeIf { it.isNotBlank() }?.let {
            Picasso.get().load(it).fit().centerCrop().into(holder.coverImage)
        }
        holder.focusOverlay.visibility = if (view.hasFocus()) View.VISIBLE else View.INVISIBLE
    }

    override fun onViewRecycled(holder: RecyclerView.ViewHolder) {
        if (holder is FeatureHolder) {
            Picasso.get().cancelRequest(holder.art)
            holder.art.setImageDrawable(null)
        }
        if (holder is ViewHolder) {
            Picasso.get().cancelRequest(holder.coverImage)
            holder.coverImage.setImageDrawable(null)
        }
        super.onViewRecycled(holder)
    }

    inner class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val poster: View = view.findViewById(R.id.stream_card_poster)
        val coverImage: ImageView = view.findViewById(R.id.cover_image)
        val title: TextView = view.findViewById(R.id.title)
        val title2: TextView = view.findViewById(R.id.title2)
        val year: TextView = view.findViewById(R.id.year)
        val focusOverlay: View = view.findViewById(R.id.focus_overlay)

        init {
            view.setOnFocusChangeListener { _, focused ->
                focusOverlay.visibility = if (focused) View.VISIBLE else View.INVISIBLE
            }
            view.setOnClickListener {
                val position = bindingAdapterPosition - featureOffset
                entries.getOrNull(position)?.let { item -> clickListener?.onItemClick(it, item, position) }
            }
        }
    }

    private class FeatureHolder(view: View) : RecyclerView.ViewHolder(view) {
        val art: ImageView = view.findViewById(R.id.stream_feature_art)
        val title: TextView = view.findViewById(R.id.stream_feature_title)
        val meta: TextView = view.findViewById(R.id.stream_feature_meta)
        val synopsis: TextView = view.findViewById(R.id.stream_feature_synopsis)
        val action: View = view.findViewById(R.id.stream_feature_action)
    }

    private inner class LoadingHolder(view: View) : RecyclerView.ViewHolder(view) {
        init { view.minimumHeight = height }
    }

    private companion object {
        const val NORMAL = 0
        const val LOADING = 1
        const val FEATURE = 2
    }
}
