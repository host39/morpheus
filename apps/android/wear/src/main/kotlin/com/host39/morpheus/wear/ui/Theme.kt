package com.host39.morpheus.wear.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material3.ColorScheme
import androidx.wear.compose.material3.MaterialTheme
import com.host39.morpheus.wear.R

/** The colors of one screen. Black saves power, and amber keeps the eyes used to the dark. */
data class WristColors(
    val background: Color,
    val text: Color,
    val detail: Color,
    val filled: Color,
    val onFilled: Color,
    val outlined: Color,
    val border: Color,
)

val DuskColors =
    WristColors(
        background = Color.Black,
        text = Color(0xFFF1EFF7),
        detail = Color(0xFFA9AEC9),
        filled = Color(0xFFF29E8E),
        onFilled = Color(0xFF1B1530),
        outlined = Color(0xFF171B2C),
        border = Color(0xFF3A4160),
    )

val AmberColors =
    WristColors(
        background = Color.Black,
        text = Color(0xFFE0A35E),
        detail = Color(0xFFB87A3E),
        filled = Color(0xFFE0A35E),
        onFilled = Color(0xFF120B05),
        outlined = Color(0xFF120B05),
        border = Color(0xFF6B4726),
    )

val DawnColors =
    WristColors(
        background = Color(0xFF1B2245),
        text = Color(0xFFF7ECD6),
        detail = Color(0xFFBFC3DC),
        filled = Color(0xFFF7ECD6),
        onFilled = Color(0xFF1B2245),
        outlined = Color(0xFF1B2245),
        border = Color(0xFF8A6A45),
    )

val ConnectedColor = Color(0xFF8CC9A1)

@OptIn(ExperimentalTextApi::class)
private fun family(font: Int, weight: FontWeight): FontFamily =
    FontFamily(
        Font(
            font,
            weight,
            variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight)),
        ),
    )

private val Headings = family(R.font.nunito, FontWeight.ExtraBold)
private val Body = family(R.font.inter, FontWeight.Normal)
private val Label = family(R.font.inter, FontWeight.SemiBold)

object WristText {
    val body = TextStyle(fontFamily = Body, fontSize = 12.sp, lineHeight = 15.sp)
    val small = TextStyle(fontFamily = Body, fontSize = 11.sp, lineHeight = 14.sp)
    val button = TextStyle(fontFamily = Label, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)

    fun heading(size: Int) =
        TextStyle(
            fontFamily = Headings,
            fontWeight = FontWeight.ExtraBold,
            fontSize = size.sp,
            lineHeight = size.sp,
            // The font has much room above and below, which a small screen does not.
            lineHeightStyle =
                LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.Both),
        )
}

/** Only the switch takes its colors from here. */
private val SwitchColors =
    ColorScheme(
        primary = DuskColors.filled,
        onPrimary = DuskColors.onFilled,
        primaryContainer = DuskColors.outlined,
        onPrimaryContainer = DuskColors.text,
        surfaceContainer = DuskColors.outlined,
        onSurface = DuskColors.text,
        onSurfaceVariant = DuskColors.detail,
    )

@Composable
fun MorpheusTheme(content: @Composable () -> Unit) =
    MaterialTheme(colorScheme = SwitchColors, content = content)
