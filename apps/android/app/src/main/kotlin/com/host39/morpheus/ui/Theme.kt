package com.host39.morpheus.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.host39.morpheus.R
import com.host39.morpheus.night.Accent
import com.host39.morpheus.night.Theme

/** Secondary is for what is in order, and tertiary for what needs the user. */
private val DarkColors =
    darkColorScheme(
        primary = Color(0xFFF29E8E),
        onPrimary = Color(0xFF0F1220),
        secondary = Color(0xFF8CC9A1),
        secondaryContainer = Color(0xFFF1EEF6),
        onSecondaryContainer = Color(0xFF0F1220),
        tertiary = Color(0xFFF29E8E),
        onTertiary = Color(0xFF0F1220),
        tertiaryContainer = Color(0xFF2A1F33),
        onTertiaryContainer = Color(0xFFF1EEF6),
        background = Color(0xFF0F1220),
        onBackground = Color(0xFFF1EEF6),
        surface = Color(0xFF0F1220),
        onSurface = Color(0xFFF1EEF6),
        onSurfaceVariant = Color(0xFFA9ADC6),
        surfaceContainerLow = Color(0xFF181C30),
        surfaceContainer = Color(0xFF181C30),
        surfaceContainerHigh = Color(0xFF181C30),
        surfaceContainerHighest = Color(0xFF2A3050),
        outline = Color(0xFF6A7096),
        outlineVariant = Color(0xFF2C3150),
    )

private val LightColors =
    lightColorScheme(
        primary = Color(0xFF23305E),
        onPrimary = Color(0xFFFFFFFF),
        secondary = Color(0xFF3B7A4E),
        secondaryContainer = Color(0xFF23305E),
        onSecondaryContainer = Color(0xFFFFFFFF),
        tertiary = Color(0xFFC4523F),
        onTertiary = Color(0xFFFFFFFF),
        tertiaryContainer = Color(0xFFFCECE9),
        onTertiaryContainer = Color(0xFF1B2445),
        background = Color(0xFFF4F3F8),
        onBackground = Color(0xFF1B2445),
        surface = Color(0xFFF4F3F8),
        onSurface = Color(0xFF1B2445),
        onSurfaceVariant = Color(0xFF565D7A),
        surfaceContainerLow = Color(0xFFFFFFFF),
        surfaceContainer = Color(0xFFFFFFFF),
        surfaceContainerHigh = Color(0xFFFFFFFF),
        surfaceContainerHighest = Color(0xFFE4E3EE),
        outline = Color(0xFF8A8FAA),
        outlineVariant = Color(0xFFDEDDEA),
    )

/** Colors of the graphs. Neighbouring stages stay apart for color blind readers in both themes. */
@Immutable
data class GraphColors(
    val awake: Color,
    val rem: Color,
    val light: Color,
    val deep: Color,
    val asleep: Color,
    val movement: Color,
    val heart: Color,
    val lux: Color,
    val noise: Color,
)

private val DarkGraphColors =
    GraphColors(
        awake = Color(0xFFE27D6B),
        rem = Color(0xFFA04FB8),
        light = Color(0xFF5FA3E0),
        deep = Color(0xFF4660C8),
        asleep = Color(0xFF7D8DD6),
        movement = Color(0xFF7D8DD6),
        heart = Color(0xFFD9708F),
        lux = Color(0xFFD59A5A),
        noise = Color(0xFF5FB3A1),
    )

private val LightGraphColors =
    GraphColors(
        awake = Color(0xFFD9705F),
        rem = Color(0xFF8E4FB0),
        light = Color(0xFF5C9BD8),
        deep = Color(0xFF2F48A8),
        asleep = Color(0xFF3A4A8C),
        movement = Color(0xFF3A4A8C),
        heart = Color(0xFFB03A60),
        lux = Color(0xFFA8691F),
        noise = Color(0xFF2B7F6E),
    )

private val LocalGraphColors = staticCompositionLocalOf { DarkGraphColors }

object MorpheusTheme {
    val graphs: GraphColors
        @Composable get() = LocalGraphColors.current
}

@OptIn(ExperimentalTextApi::class)
private fun family(font: Int, vararg weights: FontWeight): FontFamily =
    FontFamily(
        weights.map {
            val settings = FontVariation.Settings(FontVariation.weight(it.weight))
            Font(font, it, variationSettings = settings)
        },
    )

private val Headings = family(R.font.nunito, FontWeight.ExtraBold)
private val Body = family(R.font.inter, FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold)

private fun heading(size: Int): TextStyle =
    TextStyle(
        fontFamily = Headings,
        fontWeight = FontWeight.ExtraBold,
        fontSize = size.sp,
        lineHeight = (size * 1.15).sp,
    )

private val MorpheusTypography =
    with(Typography()) {
        copy(
            displayLarge = heading(84),
            displayMedium = heading(52),
            headlineLarge = heading(30),
            headlineSmall = heading(24),
            titleLarge = heading(20),
            titleMedium =
                titleMedium.copy(
                    fontFamily = Body,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.sp,
                ),
            bodyLarge = bodyLarge.copy(fontFamily = Body, letterSpacing = 0.sp),
            bodyMedium = bodyMedium.copy(fontFamily = Body, letterSpacing = 0.sp),
            bodySmall = bodySmall.copy(fontFamily = Body, letterSpacing = 0.sp),
            labelLarge = labelLarge.copy(fontFamily = Body, letterSpacing = 0.sp),
            labelMedium = labelMedium.copy(fontFamily = Body, letterSpacing = 0.sp),
            labelSmall = labelSmall.copy(fontFamily = Body, letterSpacing = 0.sp),
        )
    }

private val MorpheusShapes =
    Shapes(medium = RoundedCornerShape(14.dp), large = RoundedCornerShape(16.dp))

/** The color of buttons and choices. */
fun Accent.toColor(dark: Boolean): Color =
    when (this) {
        Accent.DAWN -> if (dark) DarkColors.primary else LightColors.primary
        Accent.DUSK -> if (dark) DarkGraphColors.asleep else LightGraphColors.asleep
        Accent.MEADOW -> if (dark) DarkColors.secondary else LightColors.secondary
    }

@Composable
fun Theme.isDark(): Boolean =
    when (this) {
        Theme.AUTOMATIC -> isSystemInDarkTheme()
        Theme.DARK -> true
        Theme.LIGHT -> false
    }

@Composable
fun MorpheusTheme(
    dark: Boolean = isSystemInDarkTheme(),
    accent: Accent = Accent.DAWN,
    content: @Composable () -> Unit,
) {
    val colors = if (dark) DarkColors else LightColors
    CompositionLocalProvider(
        LocalGraphColors provides if (dark) DarkGraphColors else LightGraphColors,
    ) {
        MaterialTheme(
            colorScheme = colors.copy(primary = accent.toColor(dark)),
            shapes = MorpheusShapes,
            typography = MorpheusTypography,
            content = content,
        )
    }
}
