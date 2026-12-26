package org.popcorntime.ui

import android.content.Context
import android.util.AttributeSet
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.AbstractComposeView

class SharedMessageView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyleAttr: Int = 0,
) : AbstractComposeView(context, attrs, defStyleAttr) {
    private var message by mutableStateOf("")

    fun setText(text: CharSequence?) {
        message = text?.toString().orEmpty()
    }

    @Composable
    override fun Content() {
        CatalogMessage(message)
    }
}
