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
                    line(3f, 10f, 12f, 3f, 21f, 10f)
                    line(5f, 9f, 5f, 21f, 10f, 21f, 10f, 15f, 14f, 15f, 14f, 21f, 19f, 21f, 19f, 9f)
                }
                "library" -> {
                    line(4f, 5f, 4f, 20f); line(8f, 5f, 8f, 20f)
                    line(12f, 5f, 17f, 4f, 21f, 19f, 16f, 20f, 12f, 5f)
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
