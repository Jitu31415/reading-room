package app.readingroom.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import app.readingroom.AppContainer
import app.readingroom.data.prefs.AppPrefs

val LocalContainer = staticCompositionLocalOf<AppContainer> { error("AppContainer not provided") }
val LocalTokens = staticCompositionLocalOf { Themes.Light }

private fun Long.c() = Color(this)

/** Maps the web app's CSS tokens onto a Material colour scheme. */
private fun Tokens.scheme() = (if (dark) darkColorScheme() else lightColorScheme()).copy(
    primary = accent.c(), onPrimary = (if (dark) bg else surface).c(),
    primaryContainer = card.c(), onPrimaryContainer = fg.c(),
    secondary = accent.c(), onSecondary = (if (dark) bg else surface).c(),
    secondaryContainer = card.c(), onSecondaryContainer = fg.c(),
    background = bg.c(), onBackground = fg.c(),
    surface = surface.c(), onSurface = fg.c(),
    surfaceVariant = card.c(), onSurfaceVariant = muted.c(),
    surfaceTint = accent.c(),
    surfaceContainerLowest = bg.c(), surfaceContainerLow = surface.c(), surfaceContainer = surface.c(),
    surfaceContainerHigh = card.c(), surfaceContainerHighest = card.c(),
    outline = muted.c(), outlineVariant = rule.c(),
    error = err.c(), onError = Color.White,
)

private val Serif = FontFamily.Serif

/** Headings and body text in a serif face, UI chrome (labels, buttons) in the system sans. */
private fun typography(): Typography {
    val base = Typography()
    fun TextStyle.serif(weight: FontWeight = FontWeight.SemiBold) = copy(fontFamily = Serif, fontWeight = weight)
    return base.copy(
        headlineLarge = base.headlineLarge.serif(), headlineMedium = base.headlineMedium.serif(), headlineSmall = base.headlineSmall.serif(),
        titleLarge = base.titleLarge.serif(), titleMedium = base.titleMedium.serif(), titleSmall = base.titleSmall.serif(),
        bodyLarge = base.bodyLarge.copy(fontFamily = Serif, lineHeight = 26.sp),
        bodyMedium = base.bodyMedium.copy(fontFamily = Serif, lineHeight = 22.sp),
    )
}

/** Resolves the saved preference ("system" follows the device) into concrete tokens. */
@Composable
fun rememberTokens(prefs: AppPrefs): Tokens {
    val name by prefs.theme.collectAsState()
    return Themes.resolve(name, isSystemInDarkTheme())
}

@Composable
fun ReadingRoomTheme(content: @Composable () -> Unit) {
    val prefs = LocalContainer.current.prefs
    val tokens = rememberTokens(prefs)
    val fontSize by prefs.fontSize.collectAsState()
    val density = LocalDensity.current
    // The 14..28 slider is scaled against the 17 default and multiplied with the system font scale,
    // so the device's accessibility setting still counts.
    val scaled = Density(density.density, density.fontScale * fontSize / AppPrefs.DEFAULT_FONT.toFloat())

    val view = LocalView.current
    if (!view.isInEditMode) {
        val window = (LocalContext.current as? android.app.Activity)?.window
        SideEffect {
            if (window != null) {
                val ctl = WindowCompat.getInsetsController(window, view)
                ctl.isAppearanceLightStatusBars = !tokens.dark
                ctl.isAppearanceLightNavigationBars = !tokens.dark
            }
        }
    }

    CompositionLocalProvider(LocalTokens provides tokens, LocalDensity provides scaled) {
        MaterialTheme(colorScheme = tokens.scheme(), typography = typography(), content = content)
    }
}
