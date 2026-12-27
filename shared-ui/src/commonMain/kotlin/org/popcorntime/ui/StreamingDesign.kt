// SPDX-License-Identifier: GPL-3.0-or-later
package org.popcorntime.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun StreamingHero(
    art: ImageBitmap?,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(20.dp)
    Box(
        modifier.fillMaxWidth().defaultMinSize(minHeight = 240.dp).clip(shape)
            .background(StreamingPalette.surface).border(1.dp, StreamingPalette.border, shape),
        contentAlignment = Alignment.CenterStart,
    ) {
        if (art != null) {
            Image(art, contentDescription = null, modifier = Modifier.matchParentSize(),
                contentScale = ContentScale.Crop)
        }
        Box(Modifier.matchParentSize().background(Brush.horizontalGradient(
            listOf(StreamingPalette.background.copy(alpha = .98f),
                StreamingPalette.background.copy(alpha = .82f),
                StreamingPalette.background.copy(alpha = .15f)))))
        Column(Modifier.widthIn(max = 630.dp).padding(24.dp), content = content)
    }
}

@Composable
fun StreamingAction(
    text: String,
    onClick: () -> Unit,
    primary: Boolean = false,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(13.dp)
    Box(
        modifier.onFocusChanged { focused = it.isFocused }.clip(shape)
            .background(if (primary) StreamingPalette.accent else StreamingPalette.surface)
            .border(if (focused) 2.dp else 1.dp,
                if (focused) StreamingPalette.text else StreamingPalette.border, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .defaultMinSize(minHeight = 44.dp).padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(text, style = TextStyle(
            color = if (primary) StreamingPalette.primaryText else StreamingPalette.text,
            fontSize = 15.sp, fontWeight = FontWeight.SemiBold))
    }
}

@Composable
fun StreamingPosterCard(
    title: String,
    year: String,
    poster: ImageBitmap?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(12.dp)
    Column(modifier.onFocusChanged { focused = it.isFocused }.clickable(role = Role.Button, onClick = onClick)) {
        Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(shape)
            .background(StreamingPalette.raised)
            .border(if (focused) 2.dp else 1.dp,
                if (focused) StreamingPalette.accent else StreamingPalette.border, shape),
            contentAlignment = Alignment.Center) {
            if (poster != null) Image(poster, contentDescription = null, modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop)
            else BasicText(title.take(1), style = TextStyle(color = StreamingPalette.muted, fontSize = 26.sp))
        }
        Spacer(Modifier.height(8.dp))
        BasicText(title, maxLines = 2, overflow = TextOverflow.Ellipsis,
            style = TextStyle(color = StreamingPalette.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold))
        if (year.isNotBlank()) BasicText(year, style = TextStyle(color = StreamingPalette.muted, fontSize = 13.sp))
    }
}
