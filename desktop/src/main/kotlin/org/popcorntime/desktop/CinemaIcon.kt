// SPDX-License-Identifier: GPL-3.0-or-later
package org.popcorntime.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.dp

/** Small line icons drawn in a 24-unit coordinate space. */
@Composable
internal fun CinemaIcon(name: String, color: Color, modifier: Modifier = Modifier.size(24.dp)) {
    Canvas(modifier) {
        withTransform({ scale(size.width / 24f, size.height / 24f, Offset.Zero) }) {
            val stroke = Stroke(width = 1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            fun line(vararg points: Float) {
                val path = Path().apply {
                    moveTo(points[0], points[1])
                    for (i in 2 until points.size step 2) lineTo(points[i], points[i + 1])
                }
                drawPath(path, color, style = stroke)
            }
            fun circle(x: Float, y: Float, radius: Float) =
                drawCircle(color, radius, Offset(x, y), style = stroke)
            when (name) {
                "brand" -> {
                    line(4f, 10f, 7f, 22f, 17f, 22f, 20f, 10f, 4f, 10f)
                    line(9f, 13f, 10f, 19f)
                    line(15f, 13f, 14f, 19f)
                    circle(7f, 7f, 2.5f); circle(12f, 5f, 3f); circle(17f, 7f, 2.5f)
                }
                "catalog" -> {
                    circle(12f, 12f, 9f)
                    line(16f, 8f, 13.5f, 14f, 8f, 16f, 10.5f, 10f, 16f, 8f)
                }
                "library" -> {
                    line(6f, 4f, 18f, 4f, 18f, 21f, 12f, 17f, 6f, 21f, 6f, 4f)
                }
                "search" -> { circle(10.5f, 10.5f, 6.5f); line(15.5f, 15.5f, 21f, 21f) }
                "chevron" -> line(9f, 6f, 15f, 12f, 9f, 18f)
                "movie" -> {
                    line(3f, 4f, 21f, 4f, 21f, 20f, 3f, 20f, 3f, 4f)
                    line(7.5f, 4f, 7.5f, 20f); line(16.5f, 4f, 16.5f, 20f)
                    line(3f, 9f, 7.5f, 9f); line(3f, 15f, 7.5f, 15f)
                    line(16.5f, 9f, 21f, 9f); line(16.5f, 15f, 21f, 15f)
                }
                "series" -> {
                    line(4f, 6f, 20f, 6f, 21f, 8f, 21f, 18f, 19f, 19f, 5f, 19f, 3f, 17f, 3f, 8f, 4f, 6f)
                    line(8f, 2f, 12f, 6f, 16f, 2f); line(9f, 22f, 15f, 22f)
                }
                "profiles" -> {
                    circle(12f, 8f, 4f)
                    val path = Path().apply { moveTo(4f, 21f); cubicTo(4f, 12f, 20f, 12f, 20f, 21f) }
                    drawPath(path, color, style = stroke)
                }
                "open" -> {
                    line(3f, 8f, 3f, 20f, 21f, 20f, 21f, 10f, 12f, 10f, 9f, 6f, 3f, 6f, 3f, 8f)
                }
                "download" -> {
                    line(12f, 3f, 12f, 15f, 7f, 10f)
                    line(12f, 15f, 17f, 10f); line(4f, 16f, 4f, 21f, 20f, 21f, 20f, 16f)
                }
                "settings" -> {
                    circle(12f, 12f, 4f); circle(12f, 12f, 8f)
                    line(12f, 1f, 12f, 4f); line(12f, 20f, 12f, 23f)
                    line(1f, 12f, 4f, 12f); line(20f, 12f, 23f, 12f)
                }
            }
        }
    }
}
