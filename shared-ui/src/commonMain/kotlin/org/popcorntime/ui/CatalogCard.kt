package org.popcorntime.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun CatalogMessage(message: String, modifier: Modifier = Modifier) {
    BasicText(message, modifier, style = TextStyle(color = Color(0xFFADB5C4), fontSize = 16.sp))
}

@Composable
fun CatalogCard(title: String, year: String, poster: ImageBitmap? = null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Color(0xFF1B202B))
            .clickable(onClick = onClick).padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (poster != null) {
            Image(poster, contentDescription = null, modifier = Modifier.size(56.dp, 84.dp)
                .clip(RoundedCornerShape(5.dp)), contentScale = ContentScale.Crop)
            Spacer(Modifier.width(14.dp))
        }
        Column(Modifier.padding(6.dp)) {
            BasicText(title, style = TextStyle(color = Color(0xFFF5F7FA), fontSize = 18.sp))
            if (year.isNotEmpty()) CatalogMessage(year)
        }
    }
}
