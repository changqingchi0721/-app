package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

@Immutable
data class KikimoraExtendedColors(
    val paperBackground: Color = WarmPaper,
    val postcardSurface: Color = PostcardWhite,
    val creamSurface: Color = WarmCream,
    val cardBorder: Color = PaperBorder,
    val narrationAccent: Color = NarrationRule,
    val warmBrownTitle: Color = WarmBrown,
    val warmBrownSoftBg: Color = WarmBrownSoft,
    val inkText: Color = InkBrown,
    val narrationText: Color = WarmGray,
    val userBubble: Color = SakuraMist,
    val sakuraAccent: Color = SakuraRose,
    val sakuraDeep: Color = SakuraRoseDeep,
    val sakuraGlow: Color = SakuraGlow,
    val onlineDot: Color = SoftSage,
    val demoDot: Color = WarmAmber,
    val gentleError: Color = MutedRoseError,
    val gentleErrorBg: Color = MutedRoseErrorBg
)

val LocalKikimoraColors = staticCompositionLocalOf { KikimoraExtendedColors() }

private val KikimoraColorScheme = lightColorScheme(
    primary = WarmBrown,
    onPrimary = PostcardWhite,
    primaryContainer = WarmBrownSoft,
    onPrimaryContainer = InkBrown,
    secondary = SakuraRose,
    onSecondary = PostcardWhite,
    secondaryContainer = SakuraMist,
    onSecondaryContainer = InkBrown,
    tertiary = SakuraRoseDeep,
    onTertiary = PostcardWhite,
    background = WarmPaper,
    onBackground = InkBrown,
    surface = PostcardWhite,
    onSurface = InkBrown,
    surfaceVariant = WarmCream,
    onSurfaceVariant = WarmGray,
    outline = PaperBorder,
    outlineVariant = NarrationRule,
    error = MutedRoseError,
    onError = PostcardWhite,
    errorContainer = MutedRoseErrorBg,
    onErrorContainer = MutedRoseError
)

private val KikimoraShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun KikimoraTheme(
    content: @Composable () -> Unit
) {
    val extendedColors = KikimoraExtendedColors()
    CompositionLocalProvider(LocalKikimoraColors provides extendedColors) {
        MaterialTheme(
            colorScheme = KikimoraColorScheme,
            typography = Typography,
            shapes = KikimoraShapes,
            content = content
        )
    }
}

object KikimoraColors {
    val current: KikimoraExtendedColors
        @Composable
        get() = LocalKikimoraColors.current
}
