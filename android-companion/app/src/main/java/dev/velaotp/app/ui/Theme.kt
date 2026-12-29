package dev.velaotp.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color

/** A complete palette. `dark` also drives system bar icon colour. */
data class ThemeSpec(
    val id: String,
    val label: String,
    val dark: Boolean,
    val ink: Color,
    val panel: Color,
    val panelHi: Color,
    val hair: Color,
    val textHi: Color,
    val textMid: Color,
    val textLo: Color,
    val mint: Color,
    val mintInk: Color,
    val coral: Color,
    val amber: Color,
    val sky: Color
)

object Themes {
    val all = listOf(
        ThemeSpec(
            id = "ink", label = "暗夜", dark = true,
            ink = Color(0xFF07090D), panel = Color(0xFF10141B), panelHi = Color(0xFF171C25), hair = Color(0xFF1E2530),
            textHi = Color(0xFFF3F6F8), textMid = Color(0xFF97A2B2), textLo = Color(0xFF7A8697),
            mint = Color(0xFF57E3C2), mintInk = Color(0xFF04231C),
            coral = Color(0xFFF0766E), amber = Color(0xFFE8B45A), sky = Color(0xFF7FB2F0)
        ),
        ThemeSpec(
            id = "day", label = "浅色", dark = false,
            ink = Color(0xFFF2F5F8), panel = Color(0xFFFFFFFF), panelHi = Color(0xFFE7EDF2), hair = Color(0xFFD3DCE4),
            textHi = Color(0xFF101827), textMid = Color(0xFF49576A), textLo = Color(0xFF5C6A7C),
            mint = Color(0xFF0B7A68), mintInk = Color(0xFFFFFFFF),
            coral = Color(0xFFC0392B), amber = Color(0xFFA5640A), sky = Color(0xFF2563C4)
        ),
        ThemeSpec(
            id = "ocean", label = "深海", dark = true,
            ink = Color(0xFF07101C), panel = Color(0xFF0E1A2B), panelHi = Color(0xFF15253B), hair = Color(0xFF23344D),
            textHi = Color(0xFFEEF4FB), textMid = Color(0xFF9DB0C8), textLo = Color(0xFF8094AD),
            mint = Color(0xFF6CB8FF), mintInk = Color(0xFF04182E),
            coral = Color(0xFFFF7B72), amber = Color(0xFFF2B15C), sky = Color(0xFF9CC9FF)
        ),
        ThemeSpec(
            id = "forest", label = "森林", dark = true,
            ink = Color(0xFF06120D), panel = Color(0xFF0D1D15), panelHi = Color(0xFF14291E), hair = Color(0xFF20382B),
            textHi = Color(0xFFF0F7F2), textMid = Color(0xFF9AB3A3), textLo = Color(0xFF82998B),
            mint = Color(0xFF6FE3A8), mintInk = Color(0xFF04231A),
            coral = Color(0xFFF0766E), amber = Color(0xFFE8B45A), sky = Color(0xFF8CC7F5)
        )
    )

    fun byId(id: String?): ThemeSpec = all.firstOrNull { it.id == id } ?: all.first()
}

/**
 * Active palette. Every colour is a state-backed getter, so composables that read
 * `VelaPalette.Panel` etc. recompose automatically when [apply] switches the theme.
 */
object VelaPalette {
    private var spec by mutableStateOf(Themes.all.first())

    var isDark by mutableStateOf(true)
        private set

    val themeSpec: ThemeSpec get() = spec
    val currentId: String get() = spec.id
    val currentLabel: String get() = spec.label

    val Ink: Color get() = spec.ink
    val Panel: Color get() = spec.panel
    val PanelHi: Color get() = spec.panelHi
    val Hair: Color get() = spec.hair
    val TextHi: Color get() = spec.textHi
    val TextMid: Color get() = spec.textMid
    val TextLo: Color get() = spec.textLo
    val Mint: Color get() = spec.mint
    val MintInk: Color get() = spec.mintInk
    val Coral: Color get() = spec.coral
    val Amber: Color get() = spec.amber
    val Sky: Color get() = spec.sky

    fun apply(next: ThemeSpec) {
        spec = next
        isDark = next.dark
    }

    fun apply(id: String?) = apply(Themes.byId(id))
}

@Composable
fun VelaOtpTheme(content: @Composable () -> Unit) {
    val p = VelaPalette.themeSpec
    val scheme = if (p.dark) {
        darkColorScheme(
            primary = p.mint,
            onPrimary = p.mintInk,
            secondary = p.textMid,
            background = p.ink,
            onBackground = p.textHi,
            surface = p.panel,
            onSurface = p.textHi,
            surfaceVariant = p.panelHi,
            onSurfaceVariant = p.textMid,
            outline = p.hair,
            error = p.coral,
            onError = Color(0xFF2A0B0A)
        )
    } else {
        lightColorScheme(
            primary = p.mint,
            onPrimary = p.mintInk,
            secondary = p.textMid,
            background = p.ink,
            onBackground = p.textHi,
            surface = p.panel,
            onSurface = p.textHi,
            surfaceVariant = p.panelHi,
            onSurfaceVariant = p.textMid,
            outline = p.hair,
            error = p.coral,
            onError = Color.White
        )
    }
    MaterialTheme(colorScheme = scheme, content = content)
}
