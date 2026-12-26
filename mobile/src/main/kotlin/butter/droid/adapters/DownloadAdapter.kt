// SPDX-License-Identifier: GPL-3.0-or-later

package butter.droid.adapters

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import butter.droid.R
import butter.droid.base.torrent.DownloadItem
import java.util.Locale
import kotlin.math.roundToInt

class DownloadAdapter(context: Context, private val callback: Callback) : RecyclerView.Adapter<DownloadAdapter.Holder>() {
    interface Callback {
        fun play(item: DownloadItem)
        fun pause(item: DownloadItem)
        fun resume(item: DownloadItem)
        fun cancel(item: DownloadItem)
    }

    private val inflater = LayoutInflater.from(context)
    private var items: List<DownloadItem> = emptyList()

    class Holder(view: View) : RecyclerView.ViewHolder(view) {
        val title: TextView = view.findViewById(R.id.download_title)
        val metadata: TextView = view.findViewById(R.id.download_metadata)
        val progress: ProgressBar = view.findViewById(R.id.download_progress)
        val actions: LinearLayout = view.findViewById(R.id.download_actions)
        private fun button(label: Int) = Button(itemView.context).apply {
            setText(label)
            actions.addView(this, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        val play = button(R.string.play)
        val pause = button(R.string.pause)
        val resume = button(R.string.resume)
        val cancel = button(R.string.cancel)
    }

    fun setItems(value: List<DownloadItem>?) { items = value.orEmpty().toList(); notifyDataSetChanged() }
    override fun getItemCount() = items.size
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        Holder(inflater.inflate(R.layout.list_download_item, parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val item = items[position]
        holder.title.text = item.getTitle()
        holder.metadata.text = metadata(item)
        holder.progress.progress = item.getProgress().roundToInt().coerceIn(0, holder.progress.max)
        val active = item.getStatus() == DownloadItem.DOWNLOADING || item.getStatus() == DownloadItem.QUEUED
        val paused = item.getStatus() == DownloadItem.PAUSED || item.getStatus() == DownloadItem.ERROR
        holder.pause.visibility = if (active) View.VISIBLE else View.GONE
        holder.resume.visibility = if (paused) View.VISIBLE else View.GONE
        holder.itemView.setOnClickListener { callback.play(item) }
        holder.play.setOnClickListener { callback.play(item) }
        holder.pause.setOnClickListener { callback.pause(item) }
        holder.resume.setOnClickListener { callback.resume(item) }
        holder.cancel.setOnClickListener { callback.cancel(item) }
    }

    private fun metadata(item: DownloadItem): String {
        val status = when (item.getStatus()) {
            DownloadItem.COMPLETED -> if (item.getProgress() >= 100f) "Complete" else "Completed"
            DownloadItem.DOWNLOADING -> String.format(Locale.US, "Downloading %.1f%%", item.getProgress())
            DownloadItem.PAUSED -> String.format(Locale.US, "Paused %.1f%%", item.getProgress())
            DownloadItem.ERROR -> "Error"
            else -> "Queued"
        }
        return listOf(item.getQuality().orEmpty().ifEmpty { "Stream" }, status, item.getSource().orEmpty().ifEmpty { "Torrentio" })
            .joinToString(" • ")
    }
}
