package app.plowmap.driver.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** Plowmap colours: a dark night palette that stays readable in a dark cab. */
object PlowmapColors {
    val Navy = Color(0xFF0B1F3A)
    val Night = Color(0xFF07111F)
    val Surface = Color(0xFF0F1B2D)
    val SurfaceHigh = Color(0xFF172840)
    val Outline = Color(0xFF34496A)
    val Ice = Color(0xFF7CC4FA)
    val OnIce = Color(0xFF00213A)
    val Text = Color(0xFFE8EEF7)
    val TextMuted = Color(0xFFA9B8CC)

    /** Blade down: the one colour on screen that must never be missed. */
    val BladeDown = Color(0xFFFFB300)
    val OnBladeDown = Color(0xFF231A00)
    val BladeUp = Color(0xFF2B3D57)
    val OnBladeUp = Color(0xFFE8EEF7)

    val Danger = Color(0xFFE5484D)
    val OnDanger = Color(0xFFFFFFFF)
    val Ok = Color(0xFF3DD68C)
    val Warning = Color(0xFFF5A524)
}

private val ColorScheme = darkColorScheme(
    primary = PlowmapColors.Ice,
    onPrimary = PlowmapColors.OnIce,
    primaryContainer = PlowmapColors.Navy,
    onPrimaryContainer = PlowmapColors.Text,
    secondary = PlowmapColors.BladeDown,
    onSecondary = PlowmapColors.OnBladeDown,
    background = PlowmapColors.Night,
    onBackground = PlowmapColors.Text,
    surface = PlowmapColors.Surface,
    onSurface = PlowmapColors.Text,
    surfaceVariant = PlowmapColors.SurfaceHigh,
    onSurfaceVariant = PlowmapColors.TextMuted,
    outline = PlowmapColors.Outline,
    error = PlowmapColors.Danger,
    onError = PlowmapColors.OnDanger,
)

private val BaseTypography = Typography()

// Slightly larger and bolder than the defaults: read at arm's length, at night, while driving.
private val PlowmapTypography = Typography(
    displayMedium = BaseTypography.displayMedium.copy(fontWeight = FontWeight.Bold),
    displaySmall = BaseTypography.displaySmall.copy(fontWeight = FontWeight.Bold),
    headlineMedium = BaseTypography.headlineMedium.copy(fontWeight = FontWeight.SemiBold),
    headlineSmall = BaseTypography.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
    titleLarge = BaseTypography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
    titleMedium = BaseTypography.titleMedium.copy(fontSize = 18.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = BaseTypography.bodyLarge.copy(fontSize = 18.sp),
    bodyMedium = BaseTypography.bodyMedium.copy(fontSize = 16.sp),
    labelLarge = BaseTypography.labelLarge.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
    labelMedium = BaseTypography.labelMedium.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium),
)

@Composable
fun PlowmapTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = ColorScheme,
        typography = PlowmapTypography,
        content = content,
    )
}
