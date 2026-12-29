package com.msgbee.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

val Honey = Color(0xFFF5A800)
val Ink = Color(0xFF1C1A17)

private val light = lightColorScheme(
    primary = Honey, onPrimary = Ink, primaryContainer = Color(0xFFFFE8B0), onPrimaryContainer = Ink,
    secondaryContainer = Color(0xFFFFF1CC), onSecondaryContainer = Ink, background = Color(0xFFFBF8F1),
    surface = Color(0xFFFBF8F1), surfaceContainer = Color.White, surfaceContainerHigh = Color.White,
)
private val dark = darkColorScheme(
    primary = Honey, onPrimary = Ink, primaryContainer = Color(0xFF574100), onPrimaryContainer = Color(0xFFFFE8B0),
    secondaryContainer = Color(0xFF3A2F10), onSecondaryContainer = Color(0xFFF4EFE4), background = Color(0xFF141310),
    surface = Color(0xFF141310), surfaceContainer = Color(0xFF1F1D19), surfaceContainerHigh = Color(0xFF29261F),
)

@Composable
fun BeeTheme(content: @Composable () -> Unit) =
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) dark else light, content = content)

object Hexagon : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val w = size.width
        val h = size.height
        return Outline.Generic(
            Path().apply {
                moveTo(w / 2, 0f); lineTo(w, h / 4); lineTo(w, 3 * h / 4)
                lineTo(w / 2, h); lineTo(0f, 3 * h / 4); lineTo(0f, h / 4); close()
            },
        )
    }
}

@Composable
fun HexAvatar(name: String, size: Dp = 46.dp) {
    val hue = (name.fold(7) { h, c -> h * 31 + c.code }.mod(360)).toFloat()
    Box(Modifier.size(size).clip(Hexagon).background(Color.hsl(hue, 0.75f, 0.76f)), contentAlignment = Alignment.Center) {
        val initials = name.filter { it.isLetter() }.take(2).uppercase().ifEmpty { "#" }
        Text(initials, color = Ink, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge)
    }
}
