package dev.velaotp.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** Palette: near-black instrument panel, one mint accent, hairline dividers. */
object VelaPalette {
    val Ink = Color(0xFF07090D)
    val Panel = Color(0xFF10141B)
    val PanelHi = Color(0xFF171C25)
    val Hair = Color(0xFF1E2530)
    val TextHi = Color(0xFFF3F6F8)
    val TextMid = Color(0xFF97A2B2)
    val TextLo = Color(0xFF7A8697)
    val Mint = Color(0xFF57E3C2)
    val MintInk = Color(0xFF04231C)
    val Coral = Color(0xFFF0766E)
    val Amber = Color(0xFFE8B45A)
    val Sky = Color(0xFF7FB2F0)
}

private val VelaOtpColors = darkColorScheme(
    primary = VelaPalette.Mint,
    onPrimary = VelaPalette.MintInk,
    secondary = VelaPalette.TextMid,
    background = VelaPalette.Ink,
    onBackground = VelaPalette.TextHi,
    surface = VelaPalette.Panel,
    onSurface = VelaPalette.TextHi,
    surfaceVariant = VelaPalette.PanelHi,
    onSurfaceVariant = VelaPalette.TextMid,
    outline = VelaPalette.Hair,
    error = VelaPalette.Coral,
    onError = Color(0xFF2A0B0A)
)

@Composable
fun VelaOtpTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = VelaOtpColors, content = content)
}
