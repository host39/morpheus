package com.host39.morpheus.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp

/** The same in both themes: a dawn sky that does not blind anyone. */
object SkyColors {
    val Sky = Color(0xFF1B2145)
    val Cloud = Color(0xFF252C56)
    val Edge = Color(0xFF4A548C)
    val Cream = Color(0xFFF7ECD8)
    val Haze = Color(0xFFC3C6DC)
    val Dawn = Color(0xFFF29E8E)
    val Ink = Color(0xFF0F1220)
}

@Composable
fun NightLink(label: String, onClick: () -> Unit) {
    TextButton(onClick) {
        Text(label, color = SkyColors.Haze, textDecoration = TextDecoration.Underline)
    }
}

@Composable
fun SkyButton(label: String, filled: Boolean, onClick: () -> Unit) {
    Button(
        onClick,
        Modifier.fillMaxWidth()
            .heightIn(min = 60.dp)
            .border(
                1.dp,
                if (filled) SkyColors.Dawn else SkyColors.Edge,
                MaterialTheme.shapes.large,
            ),
        shape = MaterialTheme.shapes.large,
        colors =
            ButtonDefaults.buttonColors(
                containerColor = if (filled) SkyColors.Dawn else Color.Transparent,
                contentColor = if (filled) SkyColors.Ink else SkyColors.Cream,
            ),
    ) {
        Text(label, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun SkyScreen(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxSize().background(SkyColors.Sky).safeDrawingPadding().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
        content = content,
    )
}
