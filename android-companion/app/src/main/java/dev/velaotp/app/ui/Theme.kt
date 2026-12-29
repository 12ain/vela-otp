package dev.velaotp.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val VelaOtpColors = darkColorScheme(
    primary = Color(0xFF2DD4BF),
    onPrimary = Color(0xFF00201C),
    secondary = Color(0xFF8B95A5),
    background = Color(0xFF0B1220),
    onBackground = Color(0xFFF1F5F9),
    surface = Color(0xFF16181D),
    onSurface = Color(0xFFF1F5F9),
    surfaceVariant = Color(0xFF171A20),
    onSurfaceVariant = Color(0xFFA3ADBB),
    error = Color(0xFFF87171)
)

@Composable
fun VelaOtpTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = VelaOtpColors, content = content)
}
