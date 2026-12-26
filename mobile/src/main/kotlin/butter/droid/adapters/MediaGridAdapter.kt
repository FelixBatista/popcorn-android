// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.adapters

import android.content.Context
import android.os.Handler
import android.os.Looper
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
import butter.droid.base.torrent.StreamInfo
import butter.droid.base.utils.LibraryStore
import butter.droid.base.utils.LocaleUtils
import butter.droid.base.utils.PixelUtils
import com.squareup.picasso.Picasso
import java.util.concurrent.Executors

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

    fun refreshFeatured() {
        if (headerCount > 0) notifyItemChanged(0)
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

    // Position is used synchronously for layout and lookup. Clicks use bindingAdapterPosition.
    @android.annotation.SuppressLint("RecyclerView")
    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        if (holder is FeaturedHolder) {
            val item = entries.firstOrNull() ?: return
            holder.boundItem = item
            holder.title.text = item.title.orEmpty()
            val synopsis = when (item) {
                is Movie -> item.synopsis
                is Show -> item.synopsis
                else -> null
            }?.takeIf { it.isNotBlank() && it != "No synopsis available" }
            holder.meta.text = synopsis ?: holder.itemView.context.getString(R.string.cinema_feature_description)
            Picasso.get().cancelRequest(holder.image)
            holder.image.setImageDrawable(null)
            val poster = item.image?.takeIf(String::isNotBlank)
            holder.image.visibility = if (poster == null) View.GONE else View.INVISIBLE
            if (poster != null) {
                Picasso.get().load(poster).fit().centerCrop().into(holder.image, object : com.squareup.picasso.Callback {
                    override fun onSuccess() {
                        if (holder.boundItem === item) holder.image.visibility = View.VISIBLE
                    }
                    override fun onError(e: Exception?) {
                        if (holder.boundItem === item) holder.image.visibility = View.GONE
                    }
                })
            }
            bindListState(holder, item)
            return
        }
        val view = holder.itemView
        val index = entryPosition(position)
        val top = if (index < columns) margin * 2 else margin
        val column = index % columns
        val first = if (LocaleUtils.currentLocaleIsRTL()) columns - 1 else 0
        val last = if (LocaleUtils.currentLocaleIsRTL()) 0 else columns - 1
        val start = if (column == first) margin * 2 else margin
        val end = if (column == last) margin * 2 else margin
        view.setPadding(start, top, end, margin * 2)
        view.layoutParams = view.layoutParams.apply { width = this@MediaGridAdapter.width; height = ViewGroup.LayoutParams.WRAP_CONTENT }
        if (holder !is ViewHolder) return
        val item = entries[index] ?: return
        val posterWidth = (width - start - end).coerceAtLeast(1)
        val posterHeight = (posterWidth * 1.5f).toInt().coerceAtLeast(1)
        holder.poster.layoutParams = holder.poster.layoutParams.apply { height = posterHeight }
        holder.title.text = item.title.orEmpty()
        holder.year.text = listOfNotNull(item.year?.takeIf(String::isNotBlank),
            item.title2?.takeIf { it.isNotBlank() && it != item.title }).joinToString(" · ")
        holder.year.visibility = if (holder.year.text.isNullOrBlank()) View.GONE else View.VISIBLE
        Picasso.get().cancelRequest(holder.coverImage)
        holder.coverImage.setImageDrawable(null)
        item.image?.takeIf { it.isNotBlank() }?.let {
            Picasso.get().load(it).resize(posterWidth, posterHeight).centerCrop().into(holder.coverImage)
        }
        holder.focusOverlay.visibility = if (view.hasFocus()) View.VISIBLE else View.INVISIBLE
    }

    override fun onViewRecycled(holder: RecyclerView.ViewHolder) {
        if (holder is FeaturedHolder) {
            holder.boundItem = null
            holder.boundProfile = null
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
        val poster: View = view.findViewById(R.id.poster_container)
        val coverImage: ImageView = view.findViewById(R.id.cover_image)
        val title: TextView = view.findViewById(R.id.title)
        val year: TextView = view.findViewById(R.id.year)
        val focusOverlay: View = view.findViewById(R.id.focus_overlay)

        init {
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
        val details: TextView = view.findViewById(R.id.cinema_featured_details)
        val list: TextView = view.findViewById(R.id.cinema_featured_list)
        var boundItem: Media? = null
        var boundProfile: String? = null

        init {
            details.setOnClickListener {
                if (isHeader(bindingAdapterPosition)) boundItem?.let { item ->
                    clickListener?.onItemClick(view, item, 0)
                }
            }
            list.setOnClickListener {
                val item = boundItem ?: return@setOnClickListener
                val profile = boundProfile ?: return@setOnClickListener
                val app = view.context.applicationContext
                val info = StreamInfo(item, null, null, null)
                val selected = list.isSelected
                list.isEnabled = false
                libraryWorker.execute {
                    val result = runCatching {
                        synchronized(LibraryStore) {
                            if (LibraryStore.activeProfileId(app) == profile && LibraryStore.allows(app, item, profile)) {
                                LibraryStore.setFlags(app, info, later = !selected)
                            }
                            LibraryStore.record(app, info)?.watchLater == true
                        }
                    }
                    mainHandler.post {
                        if (boundItem === item && boundProfile == profile && LibraryStore.activeProfileId(app) == profile) {
                            result.getOrNull()?.let(::setListSelected)
                            list.isEnabled = true
                        }
                    }
                }
            }
        }

        fun setListSelected(selected: Boolean) {
            val context = list.context
            list.isSelected = selected
            list.text = (if (selected) "✓ " else "+ ") + context.getString(butter.droid.base.R.string.plan3_list)
            list.contentDescription = context.getString(
                if (selected) butter.droid.base.R.string.plan3_remove_list else butter.droid.base.R.string.plan3_add_list
            )
        }
    }

    private fun bindListState(holder: FeaturedHolder, item: Media) {
        val app = holder.itemView.context.applicationContext
        val profile = LibraryStore.activeProfileId(app)
        val info = StreamInfo(item, null, null, null)
        holder.boundProfile = profile
        holder.setListSelected(false)
        holder.list.isEnabled = false
        libraryWorker.execute {
            val selected = runCatching { LibraryStore.record(app, info)?.watchLater == true }.getOrNull()
            mainHandler.post {
                if (holder.boundItem === item && holder.boundProfile == profile && LibraryStore.activeProfileId(app) == profile) {
                    selected?.let(holder::setListSelected)
                    holder.list.isEnabled = selected != null
                }
            }
        }
    }

    private inner class LoadingHolder(view: View) : RecyclerView.ViewHolder(view) {
        init { view.minimumHeight = height }
    }

    private companion object {
        val libraryWorker = Executors.newSingleThreadExecutor()
        val mainHandler = Handler(Looper.getMainLooper())
        const val NORMAL = 0
        const val LOADING = 1
        const val FEATURED = 2
    }
}
