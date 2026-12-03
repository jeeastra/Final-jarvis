package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import com.example.data.UiThemeConfig

private val JarvisShapes = Shapes(
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp)
)

@Composable
fun JarvisTheme(
    uiConfig: UiThemeConfig = UiThemeConfig(),
    content: @Composable () -> Unit
) {
    val bg = parseHexColor(uiConfig.bg, JarvisBg)
    val accent = parseHexColor(uiConfig.accent, JarvisAccent)
    val dim = parseHexColor(uiConfig.dim, JarvisDim)
    val card = parseHexColor(uiConfig.card, JarvisCard)

    val colorScheme = darkColorScheme(
        primary = accent,
        onPrimary = bg,
        secondary = dim,
        onSecondary = JarvisText,
        tertiary = JarvisGreen,
        background = bg,
        onBackground = JarvisText,
        surface = card,
        onSurface = JarvisText,
        surfaceVariant = card,
        onSurfaceVariant = JarvisSubtle,
        outline = accent,
        outlineVariant = dim,
        error = JarvisRed,
        onError = JarvisText
    )

    MaterialTheme(
        colorScheme = colorScheme,
        typography = jarvisTypography(uiConfig.fontSizeSp),
        shapes = JarvisShapes,
        content = content
    )
}
