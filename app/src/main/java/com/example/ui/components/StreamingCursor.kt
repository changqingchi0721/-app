package com.example.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/**
 * Text with an optional blinking streaming caret.
 *
 * The caret is drawn as a real shape at the end of the last line instead of appending a glyph:
 * the bundled fonts (Plus Jakarta Sans / Shippori Mincho) contain no U+258D block element, so a
 * text caret falls back to the system font and renders as a black tofu box on devices that have
 * no fallback for it.
 */
@Composable
fun StreamingCursorText(
    text: String,
    style: TextStyle,
    color: Color,
    showCursor: Boolean,
    cursorColor: Color,
    modifier: Modifier = Modifier
) {
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val density = LocalDensity.current

    Box(modifier = modifier) {
        Text(
            text = text,
            style = style,
            color = color,
            onTextLayout = { layout = it }
        )
        val result = layout
        if (showCursor && result != null) {
            val rect = result.getCursorRect(result.layoutInput.text.length)
            val blink = rememberInfiniteTransition(label = "streaming_caret")
            val alpha by blink.animateFloat(
                initialValue = 1f,
                targetValue = 0.12f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 620, easing = FastOutSlowInEasing),
                    repeatMode = RepeatMode.Reverse
                ),
                label = "streaming_caret_alpha"
            )
            Box(
                modifier = Modifier
                    .offset { IntOffset(rect.left.roundToInt(), rect.top.roundToInt()) }
                    .size(
                        width = 2.dp,
                        height = with(density) { rect.height.toDp() }
                    )
                    .clip(RoundedCornerShape(1.dp))
                    .background(cursorColor.copy(alpha = alpha))
            )
        }
    }
}
