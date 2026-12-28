package com.tareimbursement.app.ui

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Typography
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.tareimbursement.app.R
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.tareimbursement.app.container
import com.tareimbursement.app.data.UiPrefs

/**
 * Accent choices. [light]/[dark] are the main colour in each theme (readable as text on the page and
 * under white/dark button text); the container pairs are the soft tints behind chips, icons and
 * selected items. [fill]/[onFill] is the swatch in Settings.
 */
enum class Accent(
    val label: String, val light: Color, val lightContainer: Color, val onLightContainer: Color,
    val dark: Color, val darkContainer: Color, val fill: Color, val onFill: Color = Color.White,
) {
    NAVY("Navy & gold", Color(0xFF1E3A8A), Color(0xFFDCE5FF), Color(0xFF12265E), Color(0xFFAFC6FF), Color(0xFF243B7A), Color(0xFF1E3A8A)),
    YELLOW("Signal yellow", Color(0xFF2C2A20), Color(0xFFFFE59A), Color(0xFF2A2000), Color(0xFFFFD84D), Color(0xFF4F3F00), Color(0xFFFFCC00), Color(0xFF16181C)),
    SAFFRON("Saffron", Color(0xFFA34500), Color(0xFFFFDDC4), Color(0xFF5A2600), Color(0xFFFFB27A), Color(0xFF6A2F00), Color(0xFFFF8A1F), Color(0xFF1B0B00)),
    TEAL("Teal", Color(0xFF00655C), Color(0xFFC6EFE9), Color(0xFF003F39), Color(0xFF6ADBCB), Color(0xFF00504A), Color(0xFF0B7F72)),
    BLUE("Blue", Color(0xFF1F55C8), Color(0xFFD8E4FF), Color(0xFF0E2F78), Color(0xFF9DC0FF), Color(0xFF1F4494), Color(0xFF2F6BFF)),
    VIOLET("Violet", Color(0xFF5B35C8), Color(0xFFE6DEFF), Color(0xFF2F1580), Color(0xFFC6B5FF), Color(0xFF4428A0), Color(0xFF7046E8)),
    WALLPAPER("My wallpaper", Color(0xFF1F55C8), Color(0xFFD8E4FF), Color(0xFF0E2F78), Color(0xFF9DC0FF), Color(0xFF1F4494), Color(0xFF475569));

    companion object { fun of(s: String) = entries.firstOrNull { it.name == s } ?: NAVY }
}

internal fun lightScheme(a: Accent) = lightColorScheme(
    primary = a.light, onPrimary = Color.White, primaryContainer = a.lightContainer, onPrimaryContainer = a.onLightContainer,
    // Chips, the navigation bar and tonal buttons take the accent's own tint, so one screen never mixes two accents.
    secondary = a.light, onSecondary = Color.White, secondaryContainer = a.lightContainer, onSecondaryContainer = a.onLightContainer,
    tertiary = Color(0xFF855000), onTertiary = Color.White, tertiaryContainer = Color(0xFFFFE7B8), onTertiaryContainer = Color(0xFF4A2E00),
    background = Color(0xFFF5F7FB), onBackground = Color(0xFF0B1220), surface = Color(0xFFF5F7FB), onSurface = Color(0xFF0B1220),
    surfaceVariant = Color(0xFFE6EBF4), onSurfaceVariant = Color(0xFF475569),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF0F3F9), surfaceContainer = Color(0xFFEAEEF6),
    surfaceContainerHigh = Color(0xFFF0F3F9), surfaceContainerHighest = Color(0xFFDDE3EE),
    inverseSurface = Color(0xFF1B2436), inverseOnSurface = Color(0xFFF1F4FA), inversePrimary = a.dark,
    error = Color(0xFFB91C1C), onError = Color.White, errorContainer = Color(0xFFFFDAD6), onErrorContainer = Color(0xFF7A0D0D),
    outline = Color(0xFF6B778F), outlineVariant = Color(0xFFD5DCE8),
)

internal fun darkScheme(a: Accent) = darkColorScheme(
    primary = a.dark, onPrimary = Color(0xFF0B111C), primaryContainer = a.darkContainer, onPrimaryContainer = lerp(a.dark, Color.White, 0.6f),
    secondary = a.dark, onSecondary = Color(0xFF0B111C), secondaryContainer = a.darkContainer, onSecondaryContainer = lerp(a.dark, Color.White, 0.6f),
    tertiary = Color(0xFFF6C667), onTertiary = Color(0xFF2B1B00), tertiaryContainer = Color(0xFF523A0A), onTertiaryContainer = Color(0xFFFFE7B8),
    background = Color(0xFF0B111C), onBackground = Color(0xFFE8EDF7), surface = Color(0xFF0B111C), onSurface = Color(0xFFE8EDF7),
    surfaceVariant = Color(0xFF222C3E), onSurfaceVariant = Color(0xFFAEB9CC),
    surfaceContainerLowest = Color(0xFF070C15), surfaceContainerLow = Color(0xFF111827), surfaceContainer = Color(0xFF161E2D),
    surfaceContainerHigh = Color(0xFF1D2637), surfaceContainerHighest = Color(0xFF263044),
    inverseSurface = Color(0xFFE8EDF7), inverseOnSurface = Color(0xFF1B2436), inversePrimary = a.light,
    error = Color(0xFFFFB4AB), onError = Color(0xFF4A0505), errorContainer = Color(0xFF7F1D1D), onErrorContainer = Color(0xFFFFDAD6),
    outline = Color(0xFF7F8CA5), outlineVariant = Color(0xFF2C374B),
)

private val ColorScheme.isDark get() = surface.luminance() < 0.5f

/** "Money is fine" green: paid, all reviewed, within budget. Never used for buttons or selection. */
val ColorScheme.success: Color get() = if (isDark) Color(0xFF86DDB2) else Color(0xFF0B6B43)
val ColorScheme.successContainer: Color get() = if (isDark) Color(0xFF14462F) else Color(0xFFCFF3E0)
val ColorScheme.onSuccessContainer: Color get() = if (isDark) Color(0xFFC9F5DF) else Color(0xFF07472C)

/** Cards sit on the tinted page: white in light, one step lighter in dark. */
val ColorScheme.card: Color get() = if (isDark) surfaceContainer else surfaceContainerLowest

/** The one strong block per screen that carries the main amount. */
val ColorScheme.hero: Color get() = if (isDark) primaryContainer else primary
val ColorScheme.onHero: Color get() = if (isDark) onPrimaryContainer else onPrimary
val ColorScheme.onHeroMuted: Color get() = lerp(hero, onHero, 0.84f)

private val Plex = FontFamily(
    Font(R.font.plex_sans_regular, FontWeight.Normal), Font(R.font.plex_sans_medium, FontWeight.Medium),
    Font(R.font.plex_sans_semibold, FontWeight.SemiBold), Font(R.font.plex_sans_bold, FontWeight.Bold),
)

/** IBM Plex Sans throughout: its digits all have the same width, so amounts line up in lists. */
private val TaTypography = Typography().run {
    fun TextStyle.plex(w: FontWeight? = null) = copy(fontFamily = Plex, fontWeight = w ?: fontWeight, letterSpacing = 0.sp)
    Typography(
        displayLarge = displayLarge.plex(FontWeight.SemiBold), displayMedium = displayMedium.plex(FontWeight.SemiBold), displaySmall = displaySmall.plex(FontWeight.SemiBold),
        headlineLarge = headlineLarge.plex(FontWeight.SemiBold), headlineMedium = headlineMedium.plex(FontWeight.SemiBold), headlineSmall = headlineSmall.plex(FontWeight.SemiBold),
        titleLarge = titleLarge.plex(FontWeight.SemiBold), titleMedium = titleMedium.plex(FontWeight.SemiBold), titleSmall = titleSmall.plex(FontWeight.SemiBold),
        bodyLarge = bodyLarge.plex(), bodyMedium = bodyMedium.plex(), bodySmall = bodySmall.plex().copy(fontSize = 13.sp, lineHeight = 18.sp),
        labelLarge = labelLarge.plex(FontWeight.SemiBold), labelMedium = labelMedium.plex(FontWeight.Medium), labelSmall = labelSmall.plex(FontWeight.Medium).copy(fontSize = 12.sp),
    )
}

/** Reduce motion: every Material component jumps straight to its end state. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
private object NoMotion : MotionScheme {
    override fun <T> defaultSpatialSpec(): FiniteAnimationSpec<T> = snap()
    override fun <T> fastSpatialSpec(): FiniteAnimationSpec<T> = snap()
    override fun <T> slowSpatialSpec(): FiniteAnimationSpec<T> = snap()
    override fun <T> defaultEffectsSpec(): FiniteAnimationSpec<T> = snap()
    override fun <T> fastEffectsSpec(): FiniteAnimationSpec<T> = snap()
    override fun <T> slowEffectsSpec(): FiniteAnimationSpec<T> = snap()
}

/** Settings → Reduce motion; read by navigation and small animations. */
val LocalReduceMotion = compositionLocalOf { false }

fun UiPrefs.isDark(system: Boolean) = when (theme) { "DARK" -> true; "LIGHT" -> false; else -> system }

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun TaTheme(content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val ui by ctx.container.prefs.ui.collectAsState()
    val dark = ui.isDark(isSystemInDarkTheme())
    val accent = Accent.of(ui.accent)
    val scheme: ColorScheme = if (accent == Accent.WALLPAPER && Build.VERSION.SDK_INT >= 31) {
        if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
    } else if (dark) darkScheme(accent) else lightScheme(accent)
    val density = LocalDensity.current
    CompositionLocalProvider(
        // Text size inside the app only (on top of the phone's own font size).
        LocalDensity provides Density(density.density, density.fontScale * ui.textScale.coerceIn(0.85f, 1.4f)),
        LocalReduceMotion provides ui.reduceMotion,
    ) {
        MaterialExpressiveTheme(
            colorScheme = scheme,
            motionScheme = if (ui.reduceMotion) NoMotion else MotionScheme.expressive(),
            typography = TaTypography,
            shapes = Shapes(extraSmall = RoundedCornerShape(12.dp), small = RoundedCornerShape(12.dp), medium = RoundedCornerShape(16.dp), large = RoundedCornerShape(20.dp), extraLarge = RoundedCornerShape(28.dp)),
            content = content,
        )
    }
}
