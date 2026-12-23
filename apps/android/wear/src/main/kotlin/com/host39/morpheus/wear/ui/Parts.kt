package com.host39.morpheus.wear.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.Text

/** Fills the screen, and scrolls when the wearer wants larger letters. */
@Composable
fun WristScreen(colors: WristColors, content: @Composable ColumnScope.() -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize().background(colors.background)) {
        val screen = maxHeight
        Column(Modifier.verticalScroll(rememberScrollState())) { WristPage(screen, content) }
    }
}

/** Everything in the middle, which is where a round screen has room. */
@Composable
fun WristPage(height: Dp, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth()
            .heightIn(min = height)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterVertically),
        content = content,
    )
}

@Composable
fun Line(text: String, color: Color, style: TextStyle = WristText.body) {
    Text(text, color = color, style = style, textAlign = TextAlign.Center)
}

@Composable
fun SignLine(text: String, color: Color, sign: Color? = color, style: TextStyle = WristText.body) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (sign != null) Box(Modifier.size(7.dp).background(sign, CircleShape))
        Line(text, color, style)
    }
}

@Composable
fun WristButton(
    label: String,
    colors: WristColors,
    filled: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Button(
        onClick,
        // Large enough for a finger in the dark.
        Modifier.heightIn(min = 40.dp),
        enabled = enabled,
        colors =
            ButtonDefaults.buttonColors(
                containerColor = if (filled) colors.filled else colors.outlined,
                contentColor = if (filled) colors.onFilled else colors.text,
            ),
        border = if (filled) null else BorderStroke(1.dp, colors.border),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
    ) {
        Text(label, style = WristText.button, maxLines = 1)
    }
}
