// SPDX-License-Identifier: GPL-3.0-or-later
package org.popcorntime.desktop

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import javax.imageio.ImageIO

/** Local artwork shared with the web interface. */
internal object DesktopBrand {
    private fun image(name: String): ImageBitmap? = runCatching {
        DesktopBrand::class.java.getResourceAsStream("/web/$name")?.use { input ->
            ImageIO.read(input)?.toComposeImageBitmap()
        }
    }.getOrNull()

    val feature by lazy { image("web_feature_art.png") }
    val mark by lazy { image("web_mark.png") }
}
