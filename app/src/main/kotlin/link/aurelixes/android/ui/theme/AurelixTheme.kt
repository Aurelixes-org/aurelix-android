package link.aurelixes.android.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Centralized Vantage design system color tokens aligned with
 * `apps/web/src/styles/portal/tokens.css` and `aurelix-apple/App/UI/Theme/AurelixTheme.swift`.
 *
 * Raw hex values MUST live exclusively in this file.
 */
@Immutable
data class AurelixColors(
    val canvas: Color,
    val paper: Color,
    val surface: Color,
    val surfaceElevated: Color,
    val surfaceControl: Color,
    val rule: Color,
    val ruleStrong: Color,
    val buttonBorder: Color,
    val ink: Color,
    val inkSecondary: Color,
    val inkMuted: Color,
    val accent: Color,
    val accentHover: Color,
    val accentInk: Color,
    val accentText: Color,
    val success: Color,
    val successBg: Color,
    val warning: Color,
    val warningBg: Color,
    val danger: Color,
    val dangerBg: Color,
    val info: Color,
    val infoBg: Color,
)

val AurelixDarkColors = AurelixColors(
    canvas = Color(0xFF050506),
    paper = Color(0xFF000000),
    surface = Color(0xFF0A0A0A),
    surfaceElevated = Color(0xFF141518),
    surfaceControl = Color(0xFF161616),
    rule = Color(0xFF262626),
    ruleStrong = Color(0xFF32353E),
    buttonBorder = Color(0xFF3A3A3A),
    ink = Color(0xFFEDEDED),
    inkSecondary = Color(0xFFBDBDBD),
    inkMuted = Color(0xFF9B9B9B),
    accent = Color(0xFFC2EF74),
    accentHover = Color(0xFFD1F59A),
    accentInk = Color(0xFF1C3012),
    accentText = Color(0xFFC2EF74),
    success = Color(0xFF2BD99C),
    successBg = Color(0xFF001C12),
    warning = Color(0xFFEFC35B),
    warningBg = Color(0xFF2B2005),
    danger = Color(0xFFFF858D),
    dangerBg = Color(0xFF2D0C10),
    info = Color(0xFF64B5FF),
    infoBg = Color(0xFF001B33),
)

val AurelixLightColors = AurelixColors(
    canvas = Color(0xFFF5F6F8),
    paper = Color(0xFFFFFFFF),
    surface = Color(0xFFFFFFFF),
    surfaceElevated = Color(0xFFF0F2F5),
    surfaceControl = Color(0xFFEAECEF),
    rule = Color(0xFFE2E4E9),
    ruleStrong = Color(0xFFCBD0DA),
    buttonBorder = Color(0xFFC6CBD4),
    ink = Color(0xFF111318),
    inkSecondary = Color(0xFF4B5260),
    inkMuted = Color(0xFF6E7686),
    accent = Color(0xFFC2EF74),
    accentHover = Color(0xFFD1F59A),
    accentInk = Color(0xFF1C3012),
    accentText = Color(0xFF2F590A),
    success = Color(0xFF0F9D6E),
    successBg = Color(0xFFE6F7F1),
    warning = Color(0xFFB87D0B),
    warningBg = Color(0xFFFDF4E1),
    danger = Color(0xFFD63646),
    dangerBg = Color(0xFFFDECEF),
    info = Color(0xFF1A73E8),
    infoBg = Color(0xFFE8F2FE),
)

val LocalAurelixColors = staticCompositionLocalOf { AurelixDarkColors }

object AurelixMetrics {
    val panelRadius = 14.dp
    val cardRadius = 10.dp
    val inputRadius = 8.dp
    val hairline = 1.dp
    val minTouchTarget = 48.dp
}

val AurelixTypography = Typography(
    headlineSmall = TextStyle(
        fontWeight = FontWeight.Light,
        fontSize = 24.sp,
        lineHeight = 32.sp,
        letterSpacing = (-0.2).sp,
    ),
    titleMedium = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 16.sp,
        lineHeight = 22.sp,
    ),
    bodyMedium = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    labelLarge = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    labelMedium = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontFeatureSettings = "tnum",
    ),
)

object AurelixTheme {
    val colors: AurelixColors
        @Composable
        get() = LocalAurelixColors.current
}

@Composable
fun AurelixTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val palette = if (darkTheme) AurelixDarkColors else AurelixLightColors
    val colorScheme = if (darkTheme) {
        darkColorScheme(
            primary = palette.accent,
            onPrimary = palette.accentInk,
            background = palette.canvas,
            onBackground = palette.ink,
            surface = palette.surface,
            onSurface = palette.ink,
            surfaceVariant = palette.surfaceElevated,
            onSurfaceVariant = palette.inkSecondary,
            outline = palette.rule,
            error = palette.danger,
            onError = palette.dangerBg,
        )
    } else {
        lightColorScheme(
            primary = palette.accent,
            onPrimary = palette.accentInk,
            background = palette.canvas,
            onBackground = palette.ink,
            surface = palette.surface,
            onSurface = palette.ink,
            surfaceVariant = palette.surfaceElevated,
            onSurfaceVariant = palette.inkSecondary,
            outline = palette.rule,
            error = palette.danger,
            onError = palette.dangerBg,
        )
    }

    CompositionLocalProvider(LocalAurelixColors provides palette) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = AurelixTypography,
            content = content,
        )
    }
}
