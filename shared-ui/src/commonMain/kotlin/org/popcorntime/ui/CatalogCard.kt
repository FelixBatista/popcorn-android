package org.popcorntime.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun CatalogMessage(message: String, modifier: Modifier = Modifier) {
    BasicText(message, modifier, style = TextStyle(color = CinemaColors.secondary, fontSize = 15.sp))
}

@Composable
fun CatalogCard(title: String, year: String, poster: ImageBitmap? = null, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(shape)
                .background(CinemaColors.raised).border(1.dp, CinemaColors.border, shape),
            contentAlignment = Alignment.Center,
        ) {
            if (poster != null) {
                Image(poster, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            }
        }
        Spacer(Modifier.height(9.dp))
        BasicText(title, style = TextStyle(color = CinemaColors.text, fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold))
        if (year.isNotEmpty()) {
            Spacer(Modifier.height(3.dp))
            CatalogMessage(year)
        }
    }
}
