// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.adapters

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Shader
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
import com.squareup.picasso.Transformation

/** A recyclable catalog grid with a single optional loading row. */
class MediaGridAdapter(context: Context, items: ArrayList<Media>?, columns: Int) :
    RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    fun interface OnItemClickListener {
        fun onItemClick(view: View, item: Media, position: Int)
    }

    private val columns = columns.coerceAtLeast(1)
    private val width = (PixelUtils.getScreenWidth(context) / this.columns).coerceAtLeast(1)
    private val height = (width / 0.677).toInt().coerceAtLeast(1)
    private val margin = PixelUtils.getPixelsFromDp(context, 2)
    private val entries = ArrayList<Media?>().apply { addAll(items.orEmpty()) }
    private var clickListener: OnItemClickListener? = null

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
            notifyItemInserted(entries.lastIndex)
        }
    }

    fun removeLoading() {
        if (isLoading) {
            val position = entries.lastIndex
            entries.removeAt(position)
            notifyItemRemoved(position)
        }
    }

    override fun getItemCount() = entries.size
    override fun getItemViewType(position: Int) = if (entries[position] == null) LOADING else NORMAL

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == LOADING) {
            LoadingHolder(inflater.inflate(R.layout.media_griditem_loading, parent, false))
        } else {
            ViewHolder(inflater.inflate(R.layout.media_griditem, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        val view = holder.itemView
        view.layoutParams = view.layoutParams.apply { width = this@MediaGridAdapter.width; height = this@MediaGridAdapter.height }
        val top = if (position < columns) margin * 2 else margin
        val column = position % columns
        val first = if (LocaleUtils.currentLocaleIsRTL()) columns - 1 else 0
        val last = if (LocaleUtils.currentLocaleIsRTL()) 0 else columns - 1
        view.setPadding(if (column == first) margin * 2 else margin, top,
            if (column == last) margin * 2 else margin, margin)
        if (holder !is ViewHolder) return
        val item = entries[position] ?: return
        holder.title.text = item.title.orEmpty()
        holder.title2.text = item.title2?.takeIf { it.isNotBlank() && it != item.title }.orEmpty()
        holder.year.text = item.year.orEmpty()
        Picasso.get().cancelRequest(holder.coverImage)
        holder.coverImage.setImageDrawable(null)
        item.image?.takeIf { it.isNotBlank() }?.let {
            Picasso.get().load(it).resize(width, height).transform(Gradient).into(holder.coverImage)
        }
        holder.focusOverlay.visibility = if (view.hasFocus()) View.VISIBLE else View.INVISIBLE
    }

    override fun onViewRecycled(holder: RecyclerView.ViewHolder) {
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
                val position = bindingAdapterPosition
                entries.getOrNull(position)?.let { item -> clickListener?.onItemClick(it, item, position) }
            }
        }
    }

    private inner class LoadingHolder(view: View) : RecyclerView.ViewHolder(view) {
        init { view.minimumHeight = height }
    }

    private object Gradient : Transformation {
        override fun transform(source: Bitmap): Bitmap {
            val width = source.width
            val height = source.height
            val result = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(result)
            canvas.drawBitmap(source, 0f, 0f, null)
            source.recycle()
            val paint = Paint().apply {
                shader = LinearGradient(0f, height / 2f, 0f, height.toFloat(),
                    0xffffffff.toInt(), 0x00ffffff, Shader.TileMode.CLAMP)
                xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
            }
            canvas.drawRect(0f, height / 2f, width.toFloat(), height.toFloat(), paint)
            return result
        }
        override fun key() = "gradient()"
    }

    private companion object {
        const val NORMAL = 0
        const val LOADING = 1
    }
}
