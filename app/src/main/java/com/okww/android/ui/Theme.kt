package com.okww.android.ui

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.okww.android.ThemeMode

/*
 * Design tokens: "graphite". Neutral graphite surfaces with ivory type and controls (ink on paper in the light
 * theme), hairline edges instead of shadows and tints, and no gradients. Color is kept for state only (running,
 * paused, error), shown as small dots and icons, so an idle screen is monochrome and the one colored thing on it is
 * the thing that needs attention. Task glyphs are drawn in the foreground color (TaskArt.kt).
 */

private val DarkColors = darkColorScheme(
    primary = Color(0xFFEDEDEA),
    onPrimary = Color(0xFF121213),
    primaryContainer = Color(0xFF2A2A2C),
    onPrimaryContainer = Color(0xFFEDEDEA),
    inversePrimary = Color(0xFF3A3A3D),
    secondary = Color(0xFFBDBDB9),
    onSecondary = Color(0xFF121213),
    secondaryContainer = Color(0xFF2A2A2D),
    onSecondaryContainer = Color(0xFFE6E6E3),
    // champagne: the only hue outside the state colors, used sparingly (folder chips)
    tertiary = Color(0xFFD5BD92),
    onTertiary = Color(0xFF241B0C),
    tertiaryContainer = Color(0xFF2E281D),
    onTertiaryContainer = Color(0xFFEEDFC4),
    background = Color(0xFF0B0B0C),
    onBackground = Color(0xFFEDEDEA),
    surface = Color(0xFF0B0B0C),
    onSurface = Color(0xFFEDEDEA),
    surfaceVariant = Color(0xFF1D1D1F),
    onSurfaceVariant = Color(0xFF9D9D99),
    // no tonal tint: elevation never colors a surface
    surfaceTint = Color(0xFF0B0B0C),
    surfaceBright = Color(0xFF2C2C2E),
    surfaceDim = Color(0xFF0B0B0C),
    surfaceContainerLowest = Color(0xFF080809),
    surfaceContainerLow = Color(0xFF111112),
    surfaceContainer = Color(0xFF151516),
    surfaceContainerHigh = Color(0xFF1C1C1E),
    surfaceContainerHighest = Color(0xFF252527),
    inverseSurface = Color(0xFFEDEDEA),
    inverseOnSurface = Color(0xFF1A1A1B),
    outline = Color(0xFF48484B),
    outlineVariant = Color(0xFF252527),
    error = Color(0xFFE8877B),
    onError = Color(0xFF2A0B07),
    errorContainer = Color(0xFF2E1513),
    onErrorContainer = Color(0xFFF4C7C0),
    scrim = Color(0xFF000000),
)

private val LightColors = lightColorScheme(
    primary = Color(0xFF151515),
    onPrimary = Color(0xFFFAFAF8),
    primaryContainer = Color(0xFFE8E8E5),
    onPrimaryContainer = Color(0xFF151515),
    inversePrimary = Color(0xFFEDEDEA),
    secondary = Color(0xFF4A4A48),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFEBEBE8),
    onSecondaryContainer = Color(0xFF1C1C1B),
    tertiary = Color(0xFF85683A),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFF2E9D8),
    onTertiaryContainer = Color(0xFF2E2209),
    background = Color(0xFFF5F5F3),
    onBackground = Color(0xFF151515),
    surface = Color(0xFFF5F5F3),
    onSurface = Color(0xFF151515),
    surfaceVariant = Color(0xFFECECE9),
    onSurfaceVariant = Color(0xFF686865),
    surfaceTint = Color(0xFFF5F5F3),
    surfaceBright = Color(0xFFFFFFFF),
    surfaceDim = Color(0xFFE2E2DF),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFAFAF9),
    surfaceContainer = Color(0xFFFFFFFF),
    surfaceContainerHigh = Color(0xFFEFEFEC),
    surfaceContainerHighest = Color(0xFFE7E7E4),
    inverseSurface = Color(0xFF1C1C1E),
    inverseOnSurface = Color(0xFFF2F2F0),
    outline = Color(0xFFB8B8B4),
    outlineVariant = Color(0xFFE2E2DE),
    error = Color(0xFFB3402F),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFF7E3DF),
    onErrorContainer = Color(0xFF3E0E07),
)

/**
 * Engine/task state colors, shared by the app and the overlay: muted, and only ever used for small dots, icons and
 * hairlines. Idle is neutral on purpose, so a screen with nothing going on carries no color at all.
 */
object StatusColors {
    val Running = Color(0xFF6DBE94)
    val Paused = Color(0xFFD9AE62)
    val Idle = Color(0xFF9A9A96)
    val Off = Color(0xFF5E5E5B)
    val Error = Color(0xFFE5806F)
}

/**
 * Type scale: Material 3 sizes with weight doing the hierarchy work, tighter tracking on large text and
 * near-zero tracking on body text (the M3 defaults are tuned for very small screens).
 */
private val BaseType = Typography()
private val AppTypography = Typography(
    displaySmall = BaseType.displaySmall.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.5).sp),
    headlineLarge = BaseType.headlineLarge.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.4).sp),
    headlineMedium = BaseType.headlineMedium.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.3).sp),
    headlineSmall = BaseType.headlineSmall.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp),
    titleLarge = BaseType.titleLarge.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp),
    titleMedium = BaseType.titleMedium.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp),
    titleSmall = BaseType.titleSmall.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.05.sp),
    bodyLarge = BaseType.bodyLarge.copy(letterSpacing = 0.1.sp),
    bodyMedium = BaseType.bodyMedium.copy(letterSpacing = 0.1.sp),
    bodySmall = BaseType.bodySmall.copy(letterSpacing = 0.15.sp, lineHeight = 17.sp),
    labelLarge = BaseType.labelLarge.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.1.sp),
    labelMedium = BaseType.labelMedium.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.2.sp),
    labelSmall = BaseType.labelSmall.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.3.sp),
)

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(22.dp),
)

/** Uppercase section label ("DAILY ACTIVITIES"), used above groups of rows. */
val SectionLabelStyle: TextStyle
    @Composable @ReadOnlyComposable get() = MaterialTheme.typography.labelMedium.copy(letterSpacing = 0.8.sp)

/**
 * Motion tokens. UI transitions stay short and start fast (strong ease-out); anything the finger can
 * interrupt or that changes size uses a critically damped spring so it retargets from its current value.
 */
object Motion {
    val EaseOut = CubicBezierEasing(0.23f, 1f, 0.32f, 1f)
    val EaseInOut = CubicBezierEasing(0.77f, 0f, 0.175f, 1f)

    /** Press feedback (scale to 0.97). */
    fun <T> press(): FiniteAnimationSpec<T> = tween(durationMillis = 160, easing = EaseOut)

    /** Color and small state changes. */
    fun <T> state(): FiniteAnimationSpec<T> = tween(durationMillis = 200, easing = EaseOut)

    /** Elements entering. */
    fun <T> enter(): FiniteAnimationSpec<T> = tween(durationMillis = 220, easing = EaseOut)

    /** Elements leaving: faster than they came in. */
    fun <T> exit(): FiniteAnimationSpec<T> = tween(durationMillis = 140, easing = EaseOut)

    /** Size and position changes: critically damped, ~0.35 s response, interruptible. */
    fun <T> layout(): FiniteAnimationSpec<T> = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 380f)
}

@Composable
fun OkWwTheme(mode: ThemeMode, content: @Composable () -> Unit) {
    val dark = when (mode) {
        ThemeMode.Dark -> true
        ThemeMode.Light -> false
        ThemeMode.System -> isSystemInDarkTheme()
    }
    MaterialTheme(
        colorScheme = if (dark) DarkColors else LightColors,
        typography = AppTypography,
        shapes = AppShapes,
        content = content,
    )
}

/** True when the current color scheme is dark. */
val isDarkTheme: Boolean
    @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.background.luminance() < 0.5f
