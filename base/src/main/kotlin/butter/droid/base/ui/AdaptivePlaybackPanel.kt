// SPDX-License-Identifier: GPL-3.0-or-later
package butter.droid.base.ui

import android.app.AlertDialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import butter.droid.base.R
import butter.droid.base.content.preferences.Prefs
import butter.droid.base.utils.AdaptiveNetworkProbe
import butter.droid.base.utils.PrefUtils
import butter.droid.base.utils.StreamRecommendations
import org.popcorntime.shared.AdaptivePlayback
import java.util.Locale

/** Compact device and connection summary shared by the phone and TV home screens. */
class AdaptivePlaybackPanel @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null,
) : LinearLayout(context, attrs) {
    private fun dp(value: Int) = (value * resources.displayMetrics.density + 0.5f).toInt()
    private fun label(size: Float, colorId: Int, text: String = "") = TextView(context).apply {
        textSize = size
        setTextColor(ContextCompat.getColor(context, colorId))
        this.text = text
    }
    private fun column() = LinearLayout(context).apply { orientation = VERTICAL }
    private fun row() = LinearLayout(context).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    private fun LinearLayout.addWeighted(view: View) =
        addView(view, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

    private val speed = label(18f, R.color.cinema_text)
    private val device = label(14f, R.color.cinema_text)
    private val recommendation = label(20f, R.color.cinema_accent)
    private val fixedLabel = label(12f, R.color.cinema_secondary)
    private val graph = SpeedGraph(context)
    private var ceiling = 0

    init {
        orientation = VERTICAL
        setPadding(dp(16), dp(12), dp(16), dp(12))
        setBackgroundResource(R.drawable.cinema_glass_panel)
        val heading = row()
        heading.addWeighted(label(16f, R.color.cinema_text, context.getString(R.string.adaptive_panel_title)))
        heading.addView(action("ⓘ", context.getString(R.string.adaptive_panel_info)) { showInfo() },
            LayoutParams(dp(48), dp(44)))
        addView(heading, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        val metrics = row()
        metrics.gravity = Gravity.TOP
        val network = column()
        network.setPadding(0, 0, dp(12), 0)
        network.addView(label(11f, R.color.cinema_secondary, context.getString(R.string.adaptive_panel_network)))
        network.addView(speed)
        network.addView(graph, LayoutParams(LayoutParams.MATCH_PARENT, dp(30)))
        val preferred = column()
        preferred.addView(label(11f, R.color.cinema_secondary, context.getString(R.string.adaptive_panel_recommendation)))
        preferred.addView(recommendation)
        preferred.addView(fixedLabel)
        preferred.addView(action(context.getString(R.string.adaptive_panel_change),
            context.getString(R.string.adaptive_panel_change)) { showChoices() },
            LayoutParams(LayoutParams.WRAP_CONTENT, dp(44)))
        val hardware = column()
        hardware.setPadding(0, 0, dp(12), 0)
        hardware.addView(label(11f, R.color.cinema_secondary, context.getString(R.string.adaptive_panel_device)))
        hardware.addView(device)
        if (resources.configuration.screenWidthDp >= 600) {
            metrics.addWeighted(network)
            metrics.addWeighted(hardware)
            metrics.addWeighted(preferred)
            addView(metrics, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        } else {
            metrics.addWeighted(network)
            metrics.addWeighted(preferred)
            addView(metrics, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            hardware.setPadding(0, dp(6), 0, 0)
            addView(hardware, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }
        refresh()
    }

    private fun action(text: String, description: String, click: () -> Unit) =
        label(15f, R.color.cinema_accent, text).apply {
            gravity = Gravity.CENTER
            contentDescription = description
            isFocusable = true
            isClickable = true
            setOnClickListener { click() }
            val states = android.graphics.drawable.StateListDrawable()
            states.addState(intArrayOf(android.R.attr.state_focused), context.getDrawable(R.drawable.cinema_primary_button))
            states.addState(intArrayOf(), context.getDrawable(R.drawable.cinema_glass_button))
            background = states
            setTextColor(ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_focused), intArrayOf()),
                intArrayOf(ContextCompat.getColor(context, R.color.cinema_primary_text),
                    ContextCompat.getColor(context, R.color.cinema_accent))
            ))
            setPadding(dp(8), 0, dp(8), 0)
        }

    private val update = object : Runnable {
        override fun run() {
            if (!isAttachedToWindow) return
            AdaptiveNetworkProbe.start(context)
            refresh()
            postDelayed(this, 3000)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        removeCallbacks(update)
        post(update)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(update)
        super.onDetachedFromWindow()
    }

    private fun refresh() {
        val profile = StreamRecommendations.profile(context)
        ceiling = AdaptivePlayback.ceiling(profile)
        graph.setSamples(AdaptiveNetworkProbe.samples(context))
        speed.text = profile.bandwidthKbps?.let { String.format(Locale.getDefault(), "%.1f Mb/s", it / 1000.0) }
            ?: context.getString(R.string.adaptive_panel_unknown)
        val cores = Runtime.getRuntime().availableProcessors()
        val memory = profile.ramMb?.let { String.format(Locale.getDefault(), "%.1f GB RAM", it / 1024.0) }
        val screen = profile.screenHeight?.let { it.toString() + " px" }
        val acceleration = if (profile.decodeLimits?.values?.any { it.hardwareAccelerated == true } == true)
            context.getString(R.string.adaptive_panel_accelerated) else null
        device.text = listOfNotNull(screen, context.getString(R.string.adaptive_panel_cores, cores), memory, acceleration)
            .joinToString(" · ")
        val fixed = PrefUtils.get(context, Prefs.QUALITY_DEFAULT, "auto").removeSuffix("p").toIntOrNull()
        recommendation.text = if (ceiling > 0) context.getString(R.string.adaptive_panel_until, heightLabel(ceiling))
            else context.getString(R.string.adaptive_panel_unknown)
        fixedLabel.visibility = if (fixed != null) View.VISIBLE else View.GONE
        fixedLabel.text = fixed?.let { context.getString(R.string.adaptive_panel_fixed, heightLabel(it)) }.orEmpty()
    }

    private fun heightLabel(height: Int) = when (height) {
        1440 -> "2K"
        2160 -> "4K"
        4320 -> "8K"
        else -> "$height" + "p"
    }

    private fun showInfo() {
        refresh()
        val limit = if (ceiling > 0) heightLabel(ceiling) else context.getString(R.string.adaptive_panel_unknown)
        AlertDialog.Builder(context)
            .setTitle(R.string.adaptive_panel_info)
            .setMessage(context.getString(R.string.adaptive_panel_explanation, limit))
            .setPositiveButton(android.R.string.ok, null).show()
    }

    private fun showChoices() {
        refresh()
        val heights = listOf(0, 360, 480, 720, 1080, 1440, 2160, 4320)
        val current = PrefUtils.get(context, Prefs.QUALITY_DEFAULT, "auto").removeSuffix("p").toIntOrNull() ?: 0
        val labels = heights.map { height ->
            if (height == 0) context.getString(R.string.adaptive_panel_auto)
            else heightLabel(height) + if (height > ceiling)
                " · " + context.getString(R.string.adaptive_panel_above) else ""
        }.toTypedArray()
        AlertDialog.Builder(context).setTitle(R.string.adaptive_panel_change)
            .setSingleChoiceItems(labels, heights.indexOf(current).coerceAtLeast(0)) { dialog, index ->
                val height = heights[index]
                PrefUtils.save(context, Prefs.QUALITY_DEFAULT, if (height == 0) "auto" else "$height" + "p")
                dialog.dismiss()
                refresh()
            }.setNegativeButton(android.R.string.cancel, null).show()
    }

    private class SpeedGraph(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ContextCompat.getColor(context, R.color.cinema_accent)
            strokeWidth = resources.displayMetrics.density * 2
            style = Paint.Style.STROKE
        }
        private val path = Path()
        private var samples = emptyList<Long>()
        fun setSamples(values: List<Long>) {
            if (values == samples) return
            samples = values.filter { it > 0 }.takeLast(4)
            contentDescription = if (samples.isEmpty()) context.getString(R.string.adaptive_panel_unknown)
                else samples.joinToString(", ") { String.format(Locale.getDefault(), "%.1f Mb/s", it / 1000.0) }
            invalidate()
        }
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (samples.size < 2) return
            val top = paddingTop.toFloat() + 2
            val bottom = height.toFloat() - paddingBottom - 2
            val maximum = samples.maxOrNull()?.toFloat()?.coerceAtLeast(1f) ?: return
            path.reset()
            samples.forEachIndexed { index, sample ->
                val x = paddingLeft + (width - paddingLeft - paddingRight).toFloat() * index / (samples.size - 1)
                val y = bottom - (bottom - top) * sample / maximum
                if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            canvas.drawPath(path, paint)
        }
    }
}
