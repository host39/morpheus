package com.host39.morpheus.ui

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import java.time.LocalTime

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimeDialog(
    title: String,
    time: LocalTime,
    onChange: (LocalTime) -> Unit,
    onClose: () -> Unit,
) {
    val state = rememberTimePickerState(time.hour, time.minute)
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(title) },
        text = { TimeInput(state) },
        confirmButton = {
            TextButton(
                onClick = {
                    onChange(LocalTime.of(state.hour, state.minute))
                    onClose()
                },
            ) {
                Text("Set")
            }
        },
        dismissButton = { TextButton(onClose) { Text("Cancel") } },
    )
}
