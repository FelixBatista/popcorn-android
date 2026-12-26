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
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier.fillMaxWidth().clip(shape).background(CinemaColors.surface)
            .border(1.dp, CinemaColors.border.copy(alpha = .30f), shape)
            .clickable(onClick = onClick).padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (poster != null) {
            Image(poster, contentDescription = null, modifier = Modifier.size(60.dp, 88.dp)
                .clip(RoundedCornerShape(10.dp)), contentScale = ContentScale.Crop)
            Spacer(Modifier.width(14.dp))
        }
        Column(Modifier.padding(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            BasicText(title, style = TextStyle(color = CinemaColors.text, fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold))
            if (year.isNotEmpty()) CatalogMessage(year)
        }
    }
}
