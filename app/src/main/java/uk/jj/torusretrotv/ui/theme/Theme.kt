package uk.jj.torusretrotv.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import uk.jj.torusretrotv.R
import uk.jj.torusretrotv.core.AppTheme

/** Every colour a screen needs. */
@Immutable
data class Palette(
    val bg: Color, val bg2: Color, val card: Color, val cardHi: Color, val cardTop: Color,
    val text: Color, val muted: Color, val faint: Color, val outline: Color,
    val accent: Color, val accent2: Color, val onAccent: Color, val glow: Color,
    val ok: Color, val warn: Color, val danger: Color,
)

fun palette(t: AppTheme): Palette = when (t) {
    AppTheme.MIDNIGHT -> Palette(Color(0xFF05060D), Color(0xFF0C1022), Color(0xFF10152A), Color(0xFF171E38), Color(0xFF212A4A),
        Color(0xFFF1F3FB), Color(0xFFA3ABC6), Color(0xFF7F87A3), Color(0xFF2A3354),
        Color(0xFF6E8BFF), Color(0xFFFF5FD2), Color.White, Color(0xFF6E8BFF), Color(0xFF34D399), Color(0xFFFFB547), Color(0xFFFF5D73))
    AppTheme.ARCADE -> Palette(Color(0xFF07040F), Color(0xFF150A2A), Color(0xFF140C26), Color(0xFF1E1236), Color(0xFF2A1A49),
        Color(0xFFFBF5FF), Color(0xFFB7A6D6), Color(0xFF8B7BAB), Color(0xFF3A2A5E),
        Color(0xFFFF3DCB), Color(0xFF24E5FF), Color.White, Color(0xFFFF3DCB), Color(0xFF5CF2A6), Color(0xFFFFC65C), Color(0xFFFF5D73))
    AppTheme.CARBON -> Palette(Color(0xFF000000), Color(0xFF0B0B0E), Color(0xFF101114), Color(0xFF18191E), Color(0xFF22242B),
        Color(0xFFF4F5F7), Color(0xFF9DA1AB), Color(0xFF7F838D), Color(0xFF2A2C33),
        Color(0xFFE8ECF4), Color(0xFF7CC4FF), Color(0xFF0A0A0C), Color(0xFFBFC8D8), Color(0xFF34D399), Color(0xFFFFB547), Color(0xFFFF5D73))
    AppTheme.SUNSET -> Palette(Color(0xFF0D0607), Color(0xFF26100F), Color(0xFF1B0E0E), Color(0xFF261413), Color(0xFF331C1A),
        Color(0xFFFFF2EC), Color(0xFFD2ABA0), Color(0xFF9D7B71), Color(0xFF4A2A26),
        Color(0xFFFF7A45), Color(0xFFFFC94D), Color(0xFF1A0A06), Color(0xFFFF7A45), Color(0xFF5CE0A0), Color(0xFFFFC94D), Color(0xFFFF5D73))
    AppTheme.OCEAN -> Palette(Color(0xFF020C16), Color(0xFF052238), Color(0xFF061A2B), Color(0xFF0A2639), Color(0xFF10344C),
        Color(0xFFE8F6FD), Color(0xFF90B6CB), Color(0xFF6B91A6), Color(0xFF1A4560),
        Color(0xFF3FD5FF), Color(0xFF7C8CFF), Color(0xFF02131D), Color(0xFF3FD5FF), Color(0xFF4BE3A0), Color(0xFFFFC65C), Color(0xFFFF6B7D))
    AppTheme.FOREST -> Palette(Color(0xFF040D09), Color(0xFF0A2318), Color(0xFF0A1A13), Color(0xFF10261C), Color(0xFF173326),
        Color(0xFFE9F7EF), Color(0xFF93B8A4), Color(0xFF6E927F), Color(0xFF214636),
        Color(0xFF4BE3A0), Color(0xFFC6F06B), Color(0xFF04140D), Color(0xFF4BE3A0), Color(0xFF4BE3A0), Color(0xFFFFC65C), Color(0xFFFF6B7D))
}

val LocalPalette = staticCompositionLocalOf { palette(AppTheme.MIDNIGHT) }
/** True when lighter animations should be used (Settings > Motion). */
val LocalLightMotion = staticCompositionLocalOf { false }

@OptIn(ExperimentalTextApi::class)
private fun outfit(w: Int) = Font(R.font.outfit, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w)))

@OptIn(ExperimentalTextApi::class)
val Outfit = FontFamily(outfit(300), outfit(400), outfit(500), outfit(600), outfit(700), outfit(800), outfit(900))

private fun type(p: Palette) = Typography(
    displayLarge = TextStyle(fontFamily = Outfit, fontWeight = FontWeight.Black, fontSize = 64.sp, letterSpacing = (-1.5).sp, color = p.text),
    displayMedium = TextStyle(fontFamily = Outfit, fontWeight = FontWeight.ExtraBold, fontSize = 48.sp, letterSpacing = (-1).sp, color = p.text),
    displaySmall = TextStyle(fontFamily = Outfit, fontWeight = FontWeight.ExtraBold, fontSize = 40.sp, letterSpacing = (-0.8).sp, color = p.text),
    headlineLarge = TextStyle(fontFamily = Outfit, fontWeight = FontWeight.Bold, fontSize = 34.sp, letterSpacing = (-0.5).sp),
    headlineMedium = TextStyle(fontFamily = Outfit, fontWeight = FontWeight.Bold, fontSize = 26.sp),
    headlineSmall = TextStyle(fontFamily = Outfit, fontWeight = FontWeight.SemiBold, fontSize = 21.sp),
    titleLarge = TextStyle(fontFamily = Outfit, fontWeight = FontWeight.SemiBold, fontSize = 19.sp),
    titleMedium = TextStyle(fontFamily = Outfit, fontWeight = FontWeight.SemiBold, fontSize = 16.sp),
    titleSmall = TextStyle(fontFamily = Outfit, fontWeight = FontWeight.Medium, fontSize = 14.sp),
    bodyLarge = TextStyle(fontFamily = Outfit, fontWeight = FontWeight.Normal, fontSize = 17.sp, lineHeight = 25.sp),
    bodyMedium = TextStyle(fontFamily = Outfit, fontWeight = FontWeight.Normal, fontSize = 15.sp, lineHeight = 22.sp),
    bodySmall = TextStyle(fontFamily = Outfit, fontWeight = FontWeight.Normal, fontSize = 13.sp, lineHeight = 18.sp),
    labelLarge = TextStyle(fontFamily = Outfit, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, letterSpacing = 0.3.sp),
    labelMedium = TextStyle(fontFamily = Outfit, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, letterSpacing = 1.2.sp),
    labelSmall = TextStyle(fontFamily = Outfit, fontWeight = FontWeight.Bold, fontSize = 10.sp, letterSpacing = 1.4.sp),
)

@Composable
fun RetroTheme(theme: AppTheme, light: Boolean, content: @Composable () -> Unit) {
    val p = palette(theme)
    val scheme = darkColorScheme(primary = p.accent, onPrimary = p.onAccent, secondary = p.accent2, background = p.bg, onBackground = p.text,
        surface = p.card, onSurface = p.text, surfaceVariant = p.cardHi, onSurfaceVariant = p.muted, outline = p.outline, error = p.danger)
    // the pages run from the left, whichever way the TV's own language runs
    CompositionLocalProvider(LocalPalette provides p, LocalLightMotion provides light, androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Ltr) {
        MaterialTheme(colorScheme = scheme, typography = type(p), content = content)
    }
}
