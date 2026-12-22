package org.librehu.fm.ui

import android.content.Context
import android.os.Build
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import org.librehu.fm.R

/*
 * The app's look: Material 3 Expressive, the same as LibreHU-service (its ui/Theme.kt) and every LibreHU app since
 * 21/12/2026 (« je veux que toute les applications ressemble au service »), sized for a car (body text at 24 sp,
 * nothing under 20 sp). LibreHU Launcher gives light / dark and one colour, its accent: every Material role is drawn
 * from it (AccentScheme.kt). Without the launcher: wallpaper colours (Material You) on Android 12 and later, a blue
 * seed scheme below (stock Android 9 and LineageOS 16 / 17), dark with the headlights (Android's night mode).
 * Google Sans Flex (SIL OFL 1.1, third_party/GoogleSansFlex-OFL.txt).
 */

/** Colours the screens read directly ([CarColors]): derived from the Material scheme of the moment. */
data class CarPalette(
    val dark: Boolean,
    val background: Color,
    val surface: Color,
    val surfaceHigh: Color,
    val accent: Color,
    val onAccent: Color,
    val text: Color,
    val textDim: Color,
) {
    companion object {
        fun from(
            s: ColorScheme,
            dark: Boolean,
        ) = CarPalette(
            dark = dark,
            background = s.surfaceContainer,
            surface = s.surfaceContainerHigh,
            surfaceHigh = s.surfaceContainerHighest,
            accent = s.primary,
            onAccent = s.onPrimary,
            text = s.onSurface,
            textDim = s.onSurfaceVariant,
        )

        /** Before the first composition and in tests: the seed schemes. */
        fun of(dark: Boolean): CarPalette = from(if (dark) SeedDark else SeedLight, dark)
    }
}

/** Car UI colours; snapshot state so the screens recompose when the theme changes (headlights). */
object CarColors {
    var palette: CarPalette by mutableStateOf(CarPalette.of(true))

    val Background: Color get() = palette.background
    val Surface: Color get() = palette.surface
    val SurfaceHigh: Color get() = palette.surfaceHigh
    val Accent: Color get() = palette.accent
    val OnAccent: Color get() = palette.onAccent
    val Text: Color get() = palette.text
    val TextDim: Color get() = palette.textDim
}

internal val SeedDark =
    darkColorScheme(
        primary = Color(0xFF94CDF7),
        onPrimary = Color(0xFF00344F),
        primaryContainer = Color(0xFF004C70),
        onPrimaryContainer = Color(0xFFCAE6FF),
        secondary = Color(0xFFB6C9D8),
        onSecondary = Color(0xFF21323E),
        secondaryContainer = Color(0xFF374955),
        onSecondaryContainer = Color(0xFFD2E5F5),
        tertiary = Color(0xFFE9BF8F),
        onTertiary = Color(0xFF442B07),
        tertiaryContainer = Color(0xFF5E411B),
        onTertiaryContainer = Color(0xFFFFDDB8),
        error = Color(0xFFFFB4AB),
        onError = Color(0xFF690005),
        errorContainer = Color(0xFF93000A),
        onErrorContainer = Color(0xFFFFDAD6),
        background = Color(0xFF0F1417),
        onBackground = Color(0xFFDFE3E7),
        surface = Color(0xFF0F1417),
        onSurface = Color(0xFFDFE3E7),
        surfaceVariant = Color(0xFF41484D),
        onSurfaceVariant = Color(0xFFC1C7CE),
        outline = Color(0xFF8B9198),
        outlineVariant = Color(0xFF41484D),
        inverseSurface = Color(0xFFDFE3E7),
        inverseOnSurface = Color(0xFF2C3134),
        inversePrimary = Color(0xFF2A6A92),
        surfaceDim = Color(0xFF0F1417),
        surfaceBright = Color(0xFF353A3D),
        surfaceContainerLowest = Color(0xFF0A0F12),
        surfaceContainerLow = Color(0xFF171C20),
        surfaceContainer = Color(0xFF1B2024),
        surfaceContainerHigh = Color(0xFF262B2E),
        surfaceContainerHighest = Color(0xFF303539),
    )

internal val SeedLight =
    lightColorScheme(
        primary = Color(0xFF2A6A92),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFCAE6FF),
        onPrimaryContainer = Color(0xFF001E30),
        secondary = Color(0xFF4F6170),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFFD2E5F5),
        onSecondaryContainer = Color(0xFF0B1D29),
        tertiary = Color(0xFF775A2F),
        onTertiary = Color(0xFFFFFFFF),
        tertiaryContainer = Color(0xFFFFDDB8),
        onTertiaryContainer = Color(0xFF2A1800),
        error = Color(0xFFBA1A1A),
        onError = Color(0xFFFFFFFF),
        errorContainer = Color(0xFFFFDAD6),
        onErrorContainer = Color(0xFF410002),
        background = Color(0xFFF6FAFE),
        onBackground = Color(0xFF171C20),
        surface = Color(0xFFF6FAFE),
        onSurface = Color(0xFF171C20),
        surfaceVariant = Color(0xFFDDE3EA),
        onSurfaceVariant = Color(0xFF41484D),
        outline = Color(0xFF71787E),
        outlineVariant = Color(0xFFC1C7CE),
        inverseSurface = Color(0xFF2C3134),
        inverseOnSurface = Color(0xFFEDF1F5),
        inversePrimary = Color(0xFF94CDF7),
        surfaceDim = Color(0xFFD6DADF),
        surfaceBright = Color(0xFFF6FAFE),
        surfaceContainerLowest = Color(0xFFFFFFFF),
        surfaceContainerLow = Color(0xFFF0F4F8),
        surfaceContainer = Color(0xFFEAEEF2),
        surfaceContainerHigh = Color(0xFFE4E9ED),
        surfaceContainerHighest = Color(0xFFDFE3E7),
    )

private fun sans(w: Int) = Font(R.font.google_sans_flex, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w)))

internal val GoogleSans = FontFamily(sans(400), sans(500), sans(600), sans(700))

/**
 * The Material type scale (with its emphasized styles, Material 3 Expressive) in Google Sans Flex, enlarged for a car
 * screen seen from the driver's seat: body 24 sp, nothing under 20 sp. Weights and letter spacing stay Material's.
 */
internal val CarTypography: Typography =
    Typography().let { t ->
        fun TextStyle.at(
            size: Int,
            line: Int,
            weight: FontWeight? = fontWeight,
        ) = copy(fontWeight = weight, fontFamily = GoogleSans, fontSize = size.sp, lineHeight = line.sp)
        Typography(
            displayLarge = t.displayLarge.at(72, 80),
            displayMedium = t.displayMedium.at(60, 68),
            displaySmall = t.displaySmall.at(52, 60),
            headlineLarge = t.headlineLarge.at(44, 52),
            headlineMedium = t.headlineMedium.at(36, 44),
            headlineSmall = t.headlineSmall.at(30, 38),
            titleLarge = t.titleLarge.at(28, 36),
            titleMedium = t.titleMedium.at(26, 32),
            titleSmall = t.titleSmall.at(24, 30),
            bodyLarge = t.bodyLarge.at(24, 32),
            bodyMedium = t.bodyMedium.at(22, 30),
            bodySmall = t.bodySmall.at(20, 28),
            labelLarge = t.labelLarge.at(22, 28),
            labelMedium = t.labelMedium.at(20, 26),
            labelSmall = t.labelSmall.at(20, 26),
            displayLargeEmphasized = t.displayLarge.at(72, 80, FontWeight.Medium),
            displayMediumEmphasized = t.displayMedium.at(60, 68, FontWeight.Medium),
            displaySmallEmphasized = t.displaySmall.at(52, 60, FontWeight.Medium),
            headlineLargeEmphasized = t.headlineLarge.at(44, 52, FontWeight.Medium),
            headlineMediumEmphasized = t.headlineMedium.at(36, 44, FontWeight.Medium),
            headlineSmallEmphasized = t.headlineSmall.at(30, 38, FontWeight.Medium),
            titleLargeEmphasized = t.titleLarge.at(28, 36, FontWeight.Medium),
            titleMediumEmphasized = t.titleMedium.at(26, 32, FontWeight.Bold),
            titleSmallEmphasized = t.titleSmall.at(24, 30, FontWeight.Bold),
            bodyLargeEmphasized = t.bodyLarge.at(24, 32, FontWeight.Medium),
            bodyMediumEmphasized = t.bodyMedium.at(22, 30, FontWeight.Medium),
            bodySmallEmphasized = t.bodySmall.at(20, 28, FontWeight.Medium),
            labelLargeEmphasized = t.labelLarge.at(22, 28, FontWeight.Bold),
            labelMediumEmphasized = t.labelMedium.at(20, 26, FontWeight.Bold),
            labelSmallEmphasized = t.labelSmall.at(20, 26, FontWeight.Bold),
        )
    }

/** Light / dark and accent from [ThemeFollower] (headlights → night mode, or the launcher's theme). */
object CarThemeState {
    var dark: Boolean by mutableStateOf(true)

    /** Accent chosen in LibreHU Launcher (ARGB), 0 without the launcher: then the wallpaper's or the seed colours. */
    var accent: Int by mutableIntStateOf(0)
}

/**
 * The app's colours, for the screens and the home screen widget: the whole Material scheme drawn from the launcher's
 * [accent] ([accentScheme]); without the launcher ([accent] 0) the wallpaper's on Android 12 and later ([dynamic]),
 * the seed scheme before.
 */
internal fun appScheme(
    context: Context,
    dark: Boolean,
    accent: Int,
    dynamic: Boolean = Build.VERSION.SDK_INT >= 31,
): ColorScheme {
    val seed = if (dark) SeedDark else SeedLight
    return when {
        accent != 0 -> accentScheme(seed, Color(accent), dark)
        dynamic -> if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        else -> seed
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun RadioTheme(content: @Composable () -> Unit) {
    val dark = CarThemeState.dark
    val context = LocalContext.current
    val preview = LocalInspectionMode.current
    // The launcher's accent, when it gives one, wins over the wallpaper (the user chose it for all LibreHU apps).
    val accent = CarThemeState.accent
    val scheme = remember(dark, preview, accent) { appScheme(context, dark, accent, dynamic = Build.VERSION.SDK_INT >= 31 && !preview) }
    val palette = remember(scheme, dark) { CarPalette.from(scheme, dark) }
    SideEffect { if (CarColors.palette != palette) CarColors.palette = palette }
    // The palette of this very frame (the SideEffect above only lands after it): no flash of the old colours.
    if (CarColors.palette != palette) CarColors.palette = palette
    MaterialExpressiveTheme(colorScheme = scheme, motionScheme = MotionScheme.expressive(), typography = CarTypography) {
        // Components keep their Material 3 Expressive size (M 56 dp, L 96 dp: m3.material.io specs); their touch
        // area grows to the car's 76 dp around them (Google Design for Driving), Material's own mechanism.
        CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides TOUCH, content = content)
    }
}
